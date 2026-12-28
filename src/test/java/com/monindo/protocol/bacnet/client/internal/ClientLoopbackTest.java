package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.apdu.CovCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.ClientState;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** A real client against {@link FakeDevice} over UDP on 127.0.0.1 (ephemeral ports). */
@Timeout(30)
class ClientLoopbackTest {

    private static final int INSTANCE = 1001;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(INSTANCE);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final ObjectIdentifier AI2 = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 2);
    private static final long PV = PropertyIdentifier.PRESENT_VALUE.value();

    private FakeDevice device;
    private BACnetClient client;
    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(INSTANCE);
        device.put(AV1, PV, new BACnetValue.Real(21.5f));
        device.put(AV1, PropertyIdentifier.OBJECT_NAME.value(), BACnetValue.CharacterString.of("Zone 1"));
        device.put(AI2, PV, new BACnetValue.Real(-3.0f));
        client = newClient(b -> { });
        client.connect();
    }

    private BACnetClient newClient(java.util.function.Consumer<BACnetClient.Builder> custom) {
        BACnetClient.Builder b = BACnetClient.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(300))
                .retries(1)
                .resolveTimeout(Duration.ofMillis(500))
                .diagnosticListener(events::add);
        custom.accept(b);
        return b.build();
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        assertThat(device.handlerFailures).as("fake device handler failures").isEmpty();
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        try {
            return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (Exception) e.getCause();
        }
    }

    private InetSocketAddress clientAddress() {
        return ((DefaultBACnetClient) client).localAddress();
    }

    private boolean hasEvent(DiagnosticEvent.Kind kind) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            if (events.stream().anyMatch(e -> e.kind() == kind)) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    // ---- lifecycle and configuration ----------------------------------------------------------------------------

    @Test
    @Requirement("SEC-CFG-001")
    void bindAddressMustBeChosen() {
        assertThatThrownBy(() -> BACnetClient.builder().build()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void lifecycle() throws Exception {
        assertThat(client.getState()).isEqualTo(ClientState.CONNECTED);
        client.disconnect();
        assertThat(client.isConnected()).isFalse();
        assertThat(client.getState()).isEqualTo(ClientState.DISCONNECTED);
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetClosedException.class);
        client.connect();
        assertThat(await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isEqualTo(new BACnetValue.Real(21.5f));
        client.close();
        assertThat(client.getState()).isEqualTo(ClientState.CLOSED);
        assertThatThrownBy(client::connect).isInstanceOf(IllegalStateException.class);
        client.close(); // idempotent
    }

    @Test
    void closeFailsPendingRequests() throws Exception {
        device.handler = (d, from, req) -> true; // never answers
        CompletableFuture<BACnetValue> pending =
                client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE).toCompletableFuture();
        assertThat(device.nextConfirmed(5000)).isNotNull();
        client.close();
        assertThatThrownBy(() -> await(pending)).isInstanceOf(BACnetClosedException.class);
    }

    // ---- discovery ----------------------------------------------------------------------------------------------

    @Test
    @Requirement({"REQ-DISC-003", "REQ-DISC-005", "REQ-BIP-001"})
    void discoverFindsTheDevice() throws Exception {
        List<DiscoveredDevice> found = await(client.discover(Duration.ofMillis(400)));
        assertThat(found).hasSize(1);
        DiscoveredDevice d = found.get(0);
        assertThat(d.device()).isEqualTo(DEVICE);
        assertThat(d.address()).isEqualTo(device.address());
        assertThat(d.maxApduLength()).isEqualTo(1476);
        assertThat(d.vendorId()).isEqualTo(FakeDevice.VENDOR_ID);
        assertThat(client.knownDevice(DEVICE)).contains(d);
        assertThat(await(client.discover(2000, 3000, Duration.ofMillis(200)))).isEmpty();
    }

    @Test
    void unknownDeviceIsNotFound() {
        device.answerWhoIs = false;
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetDeviceNotFoundException.class);
    }

    @Test
    void discoveredDevicesPublisher() throws Exception {
        LinkedBlockingQueue<DiscoveredDevice> seen = new LinkedBlockingQueue<>();
        client.discoveredDevices().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(DiscoveredDevice item) {
                seen.add(item);
            }

            @Override
            public void onError(Throwable t) {
            }

            @Override
            public void onComplete() {
            }
        });
        Thread.sleep(100);
        await(client.discover(Duration.ofMillis(300)));
        assertThat(seen.poll(5, TimeUnit.SECONDS)).extracting(DiscoveredDevice::device).isEqualTo(DEVICE);
    }

    @Test
    @Requirement("SEC-DISC-002")
    void staticBindingIsNotOverriddenByIAm() throws Exception {
        BACnetAddress fake = BACnetAddress.ip(new InetSocketAddress(InetAddress.getLoopbackAddress(), 9));
        client.registerDevice(DEVICE, fake, 480);
        device.sendIAm(clientAddress());
        assertThat(hasEvent(DiagnosticEvent.Kind.STATIC_BINDING_CONTRADICTED)).isTrue();
        assertThat(client.knownDevice(DEVICE).orElseThrow().address()).isEqualTo(fake);
        client.forgetDevice(DEVICE);
        assertThat(client.knownDevice(DEVICE)).isEmpty();
    }

    @Test
    @Requirement("REQ-DISC-006")
    void boundDeviceIsReadWithoutDiscovery() throws Exception {
        client.registerDevice(DEVICE, device.address(), 1476);
        assertThat(await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isEqualTo(new BACnetValue.Real(21.5f));
        assertThat(device.received).noneMatch(r -> r.apdu() instanceof Apdu.UnconfirmedRequest);
    }

    // ---- property services --------------------------------------------------------------------------------------

    @Test
    @Requirement("REQ-RP-002")
    void readProperty() throws Exception {
        assertThat(await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isEqualTo(new BACnetValue.Real(21.5f));
        BACnetValue name = await(client.readProperty(DEVICE, AV1, PropertyIdentifier.OBJECT_NAME));
        assertThat(((BACnetValue.CharacterString) name).text()).isEqualTo("Zone 1");
    }

    @Test
    @Requirement("REQ-ERR-002")
    void readUnknownPropertyGivesTheError() {
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRIORITY_ARRAY)))
                .isInstanceOfSatisfying(BACnetErrorException.class, e -> {
                    assertThat(e.error().errorClass()).isEqualTo(ErrorClass.PROPERTY);
                    assertThat(e.error().errorCode()).isEqualTo(ErrorCode.UNKNOWN_PROPERTY);
                    assertThat(e.serviceChoice()).isEqualTo(ServiceChoice.READ_PROPERTY);
                });
    }

    @Test
    void rejectAndAbortArePropagated() {
        device.handler = (d, from, req) -> {
            d.send(new Apdu.Reject(req.invokeId(), 9), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetRejectException.class);
        device.handler = (d, from, req) -> {
            d.send(new Apdu.Abort(true, req.invokeId(), 4), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetAbortException.class);
    }

    @Test
    @Requirement({"REQ-RPM-002", "REQ-RPM-003"})
    void readPropertyMultipleMixesValuesAndErrors() throws Exception {
        List<PropertyResult> results = await(client.readPropertyMultiple(DEVICE, List.of(
                ReadAccessSpecification.of(AV1, PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.PRIORITY_ARRAY),
                ReadAccessSpecification.of(AI2, PropertyIdentifier.PRESENT_VALUE))));
        assertThat(results).hasSize(3);
        assertThat(results.get(0).value()).contains(new BACnetValue.Real(21.5f));
        assertThat(results.get(1).isSuccess()).isFalse();
        assertThat(results.get(1).error().orElseThrow().errorCode()).isEqualTo(ErrorCode.UNKNOWN_PROPERTY);
        assertThat(results.get(2).object()).isEqualTo(AI2);
        assertThat(results.get(2).value()).contains(new BACnetValue.Real(-3.0f));
    }

    @Test
    @Requirement({"REQ-WP-006", "SEC-WRITE-001"})
    void writePropertySendsAPriorityOnlyWhenOneIsGiven() throws Exception {
        await(client.writeProperty(DEVICE, AV1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                new BACnetValue.Real(19f)));
        assertThat(device.get(AV1, PV)).isEqualTo(new BACnetValue.Real(19f));
        assertThat(device.priorityWritten(AV1, PV)).as("none in the request: the device uses 16").isZero();

        await(client.writeProperty(DEVICE, AV1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                new BACnetValue.Real(18f), Priority.of(8)));
        assertThat(device.priorityWritten(AV1, PV)).isEqualTo(8);

        await(client.relinquish(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE, Priority.of(8)));
        assertThat(device.get(AV1, PV)).isEqualTo(BACnetValue.Null.INSTANCE);
    }

    @Test
    @Requirement("SEC-WRITE-001")
    void theDefaultPriorityOfTheClientGoesWithAWriteThatGivesNone() throws Exception {
        PropertyReference pv = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
        try (BACnetClient c = newClient(b -> b.defaultWritePriority(Priority.of(14)))) {
            c.connect();
            await(c.writeProperty(DEVICE, AV1, pv, new BACnetValue.Real(19f)));
            assertThat(device.priorityWritten(AV1, PV)).isEqualTo(14);
            await(c.writeProperty(DEVICE, AV1, pv, new BACnetValue.Real(19f), Priority.of(8)));
            assertThat(device.priorityWritten(AV1, PV)).isEqualTo(8);
            await(c.writePropertyMultiple(DEVICE, List.of(WriteAccessSpecification.of(AI2,
                    PropertyValue.of(pv, new BACnetValue.Real(2f))), WriteAccessSpecification.of(AV1,
                    new PropertyValue(pv, new BACnetValue.Real(3f), Priority.of(9))))));
            assertThat(device.priorityWritten(AI2, PV)).isEqualTo(14);
            assertThat(device.priorityWritten(AV1, PV)).isEqualTo(9);
        }
    }

    @Test
    @Requirement("REQ-WPM-002")
    void writePropertyMultiple() throws Exception {
        await(client.writePropertyMultiple(DEVICE, List.of(
                WriteAccessSpecification.of(AV1, PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                        new BACnetValue.Real(1f))),
                WriteAccessSpecification.of(AI2, PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                        new BACnetValue.Real(2f))))));
        assertThat(device.get(AI2, PV)).isEqualTo(new BACnetValue.Real(2f));
        assertThat(device.priorityWritten(AI2, PV)).as("none in the request").isZero();

        assertThatThrownBy(() -> await(client.writePropertyMultiple(DEVICE, List.of(WriteAccessSpecification.of(AV1,
                PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY), new BACnetValue.Real(1f)))))))
                .isInstanceOfSatisfying(BACnetErrorException.class, e -> {
                    assertThat(e.firstFailedWrite()).isPresent();
                    assertThat(e.firstFailedWrite().get().object()).isEqualTo(AV1);
                });
    }

    // ---- transaction state machine ------------------------------------------------------------------------------

    @Test
    @Requirement("REQ-TSM-004")
    void timeoutAfterRetries() throws Exception {
        device.handler = (d, from, req) -> true; // silent
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOfSatisfying(BACnetTimeoutException.class, e -> assertThat(e.attempts()).isEqualTo(2));
        FakeDevice.Received first = device.nextConfirmed(1000);
        FakeDevice.Received second = device.nextConfirmed(1000);
        assertThat(first).isNotNull();
        assertThat(second).isNotNull();
        // A retry is the identical request, same invoke id (REQ-TSM-004).
        assertThat(second.datagram()).isEqualTo(first.datagram());
        assertThat(client.statistics().timeouts()).isEqualTo(1);
        assertThat(client.statistics().retries()).isEqualTo(1);
    }

    @Test
    @Requirement({"REQ-APDU-016", "SEC-TSM-001"})
    void responseWithWrongServiceIsIgnored() throws Exception {
        device.handler = (d, from, req) -> {
            d.send(new Apdu.SimpleAck(req.invokeId(), ServiceChoice.WRITE_PROPERTY), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetTimeoutException.class);
        assertThat(hasEvent(DiagnosticEvent.Kind.SERVICE_MISMATCH)).isTrue();
    }

    @Test
    @Requirement({"REQ-TSM-001", "SEC-TSM-001"})
    void lateAndDuplicateAnswersAreDropped() throws Exception {
        List<Object[]> requests = new CopyOnWriteArrayList<>();
        device.handler = (d, from, req) -> {
            requests.add(new Object[] {from, req});
            d.standard(from, req);
            d.standard(from, req); // duplicate
            return true;
        };
        assertThat(await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isEqualTo(new BACnetValue.Real(21.5f));
        assertThat(hasEvent(DiagnosticEvent.Kind.UNSOLICITED_RESPONSE)).isTrue();
        // An answer from another address with the same invoke id is not matched.
        try (FakeDevice other = new FakeDevice(7)) {
            Apdu.ConfirmedRequest req = (Apdu.ConfirmedRequest) requests.get(0)[1];
            other.send(new Apdu.SimpleAck(req.invokeId(), req.serviceChoice()), clientAddress());
        }
        Thread.sleep(100);
        assertThat(client.statistics().unsolicitedResponses()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void cancellationReleasesTheTransaction() throws Exception {
        device.handler = (d, from, req) -> true;
        CompletableFuture<BACnetValue> f =
                client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE).toCompletableFuture();
        assertThat(device.nextConfirmed(5000)).isNotNull();
        f.cancel(true);
        for (int i = 0; i < 50 && client.statistics().activeTransactions() > 0; i++) {
            Thread.sleep(20);
        }
        assertThat(client.statistics().activeTransactions()).isZero();
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-DOS-001"})
    void perDeviceQueueIsBounded() throws Exception {
        client.close();
        client = newClient(b -> b.limits(ClientLimits.builder().maxInFlightPerDevice(1).maxQueuedPerDevice(1)
                .build()).apduTimeout(Duration.ofSeconds(2)));
        client.connect();
        device.handler = (d, from, req) -> true;
        await(client.resolve(DEVICE));
        CompletionStage<BACnetValue> a = client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE);
        CompletionStage<BACnetValue> b = client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE);
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetOverloadException.class);
        assertThat(client.statistics().queuedRequests()).isEqualTo(1);
        a.toCompletableFuture().cancel(true);
        b.toCompletableFuture().cancel(true);
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-DOS-005"})
    void globalInFlightCapAppliesAcrossDevices() throws Exception {
        client.close();
        // The per-device cap (8) is never reached: only the global cap (2) can hold a request back.
        client = newClient(b -> b.limits(ClientLimits.builder().maxInFlightTotal(2).maxQueuedPerDevice(1)
                .build()).apduTimeout(Duration.ofSeconds(5)));
        client.connect();
        device.handler = (d, from, req) -> true;
        try (FakeDevice other = new FakeDevice(7)) {
            other.put(AV1, PV, new BACnetValue.Real(7.0f));
            DeviceIdentifier otherId = DeviceIdentifier.of(7);
            client.registerDevice(otherId, other.address(), 1476);
            await(client.resolve(DEVICE));
            CompletionStage<BACnetValue> a = client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE);
            CompletionStage<BACnetValue> b = client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE);
            FakeDevice.Received first = device.nextConfirmed(5000);
            assertThat(first).isNotNull();
            assertThat(device.nextConfirmed(5000)).isNotNull();

            // The global cap is full: the request to the idle device waits and is not sent.
            CompletableFuture<BACnetValue> waiting =
                    client.readProperty(otherId, AV1, PropertyIdentifier.PRESENT_VALUE).toCompletableFuture();
            assertThat(other.nextConfirmed(300)).isNull();
            assertThat(waiting).isNotDone();
            assertThat(client.statistics().activeTransactions()).isEqualTo(2);
            assertThat(client.statistics().queuedRequests()).isEqualTo(1);
            // With its wait queue full, the next request to that device fails at once.
            assertThatThrownBy(() -> await(client.readProperty(otherId, AV1, PropertyIdentifier.PRESENT_VALUE)))
                    .isInstanceOf(BACnetOverloadException.class);

            // One answer frees a global slot: the waiting request is sent and completes.
            device.standard(first.source(), (Apdu.ConfirmedRequest) first.apdu());
            assertThat(await(a)).isEqualTo(new BACnetValue.Real(21.5f));
            assertThat(await(waiting)).isEqualTo(new BACnetValue.Real(7.0f));
            b.toCompletableFuture().cancel(true);
        }
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-DOS-001"})
    void theQueueIsBoundedOverAllDevices() throws Exception {
        client.close();
        // Room to wait for two requests in all; each device alone could queue 64.
        client = newClient(b -> b.limits(ClientLimits.builder().maxInFlightPerDevice(1).maxQueuedTotal(2)
                .build()).apduTimeout(Duration.ofSeconds(5)));
        client.connect();
        device.handler = (d, from, req) -> true;
        try (FakeDevice other = new FakeDevice(7)) {
            other.handler = (d, from, req) -> true;
            DeviceIdentifier otherId = DeviceIdentifier.of(7);
            client.registerDevice(otherId, other.address(), 1476);
            await(client.resolve(DEVICE));
            List<CompletionStage<BACnetValue>> accepted = new ArrayList<>();
            for (DeviceIdentifier id : List.of(DEVICE, otherId, DEVICE, otherId)) {
                accepted.add(client.readProperty(id, AV1, PropertyIdentifier.PRESENT_VALUE));
            }
            assertThat(client.statistics().activeTransactions()).isEqualTo(2);
            assertThat(client.statistics().queuedRequests()).isEqualTo(2);
            for (DeviceIdentifier id : List.of(DEVICE, otherId)) {
                assertThatThrownBy(() -> await(client.readProperty(id, AV1, PropertyIdentifier.PRESENT_VALUE)))
                        .isInstanceOf(BACnetOverloadException.class)
                        .hasMessage("more than 2 requests queued over all devices");
            }
            assertThat(client.statistics().overloadRejections()).isEqualTo(2);
            accepted.forEach(r -> r.toCompletableFuture().cancel(true));
        }
    }

    @Test
    @Requirement("SEC-DOS-002")
    void breakerOpensAfterRepeatedTimeouts() throws Exception {
        client.close();
        client = newClient(b -> b.limits(ClientLimits.builder().breakerThreshold(2)
                .breakerOpenDuration(Duration.ofSeconds(30)).build()).retries(0));
        client.connect();
        device.handler = (d, from, req) -> true;
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                    .isInstanceOf(BACnetTimeoutException.class);
        }
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetOverloadException.class);
        assertThat(hasEvent(DiagnosticEvent.Kind.BREAKER)).isTrue();
    }

    @Test
    void requestTooLargeForTheDeviceIsRefused() throws Exception {
        client.registerDevice(DEVICE, device.address(), 50);
        List<PropertyReference> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            many.add(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE));
        }
        assertThatThrownBy(() -> await(client.readPropertyMultiple(DEVICE,
                List.of(new ReadAccessSpecification(AV1, many)))))
                .isInstanceOf(com.monindo.protocol.bacnet.BACnetProtocolException.class);
    }

    // ---- segmentation -------------------------------------------------------------------------------------------

    private static byte[] readAck(ObjectIdentifier object, BACnetValue value) {
        ByteWriter w = new ByteWriter(4096);
        ValueCodec.writeContextObjectId(w, 0, object);
        ValueCodec.writeContextUnsigned(w, 1, PV);
        TagCodec.writeOpening(w, 3);
        ValueCodec.encode(w, value);
        TagCodec.writeClosing(w, 3);
        return w.toByteArray();
    }

    private static Apdu.SegmentAck nextSegmentAck(FakeDevice d) throws InterruptedException {
        while (true) {
            FakeDevice.Received r = d.received.poll(5, TimeUnit.SECONDS);
            if (r == null) {
                return null;
            }
            if (r.apdu() instanceof Apdu.SegmentAck s) {
                return s;
            }
        }
    }

    @Test
    @Requirement({"REQ-SEG-002", "REQ-SEG-003"})
    void segmentedAnswerIsReassembled() throws Exception {
        byte[] big = new byte[1000];
        Arrays.fill(big, (byte) 0x5A);
        byte[] params = readAck(AV1, new BACnetValue.OctetString(big));
        List<Apdu.SegmentAck> acks = new CopyOnWriteArrayList<>();
        device.handler = (d, from, req) -> {
            assertThat(req.segmentedResponseAccepted()).isTrue();
            int size = (params.length + 2) / 3;
            for (int seq = 0; seq < 3; seq++) {
                int off = seq * size;
                byte[] part = Arrays.copyOfRange(params, off, Math.min(params.length, off + size));
                d.send(new Apdu.ComplexAck(true, seq < 2, req.invokeId(), seq, 1, req.serviceChoice(), part), from);
                Apdu.SegmentAck ack = nextSegmentAck(d);
                acks.add(ack);
            }
            return true;
        };
        BACnetValue v = await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE));
        assertThat(((BACnetValue.OctetString) v).octets()).isEqualTo(big);
        // The handler records the last Segment-ACK after the client has already completed the read.
        for (int i = 0; i < 250 && acks.size() < 3; i++) {
            Thread.sleep(20);
        }
        assertThat(acks).hasSize(3);
        assertThat(acks).allSatisfy(a -> assertThat(a.negative()).isFalse());
        assertThat(acks).extracting(Apdu.SegmentAck::sequenceNumber).containsExactly(0, 1, 2);
        // The actual window never exceeds the proposed one (REQ-SEG-003).
        assertThat(acks).allSatisfy(a -> assertThat(a.actualWindowSize()).isBetween(1, 1));
    }

    @Test
    @Requirement("REQ-SEG-002")
    void outOfOrderSegmentGetsANegativeAck() throws Exception {
        byte[] params = readAck(AV1, new BACnetValue.OctetString(new byte[600]));
        device.handler = (d, from, req) -> {
            int half = params.length / 2;
            d.send(new Apdu.ComplexAck(true, true, req.invokeId(), 0, 4, req.serviceChoice(),
                    Arrays.copyOfRange(params, 0, half)), from);
            assertThat(nextSegmentAck(d).negative()).isFalse(); // segment 0 acknowledged at once
            d.send(new Apdu.ComplexAck(true, false, req.invokeId(), 5, 4, req.serviceChoice(),
                    Arrays.copyOfRange(params, half, params.length)), from);
            Apdu.SegmentAck nak = nextSegmentAck(d);
            assertThat(nak.negative()).isTrue();
            assertThat(nak.sequenceNumber()).isZero();
            d.send(new Apdu.ComplexAck(true, false, req.invokeId(), 1, 4, req.serviceChoice(),
                    Arrays.copyOfRange(params, half, params.length)), from);
            return true;
        };
        assertThat(await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetValue.OctetString.class);
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-DOS-003"})
    void reassemblyIsBounded() throws Exception {
        client.close();
        client = newClient(b -> b.limits(ClientLimits.builder().maxSegmentsAccepted(2).build()));
        client.connect();
        device.handler = (d, from, req) -> {
            for (int seq = 0; seq < 3; seq++) {
                d.send(new Apdu.ComplexAck(true, true, req.invokeId(), seq, 127, req.serviceChoice(), new byte[100]),
                        from);
            }
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetAbortException.class);
        boolean abortSent = false;
        for (FakeDevice.Received r; (r = device.received.poll(1, TimeUnit.SECONDS)) != null; ) {
            if (r.apdu() instanceof Apdu.Abort a && !a.fromServer()) {
                abortSent = true;
                break;
            }
        }
        assertThat(abortSent).isTrue();
    }

    @Test
    @Requirement("SEC-DOS-003")
    void stalledSegmentedAnswerTimesOutAndIsAborted() throws Exception {
        client.close();
        client = newClient(b -> b.segmentTimeout(Duration.ofMillis(200)));
        client.connect();
        device.handler = (d, from, req) -> {
            d.send(new Apdu.ComplexAck(true, true, req.invokeId(), 0, 2, req.serviceChoice(), new byte[50]), from);
            return true; // then nothing
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetTimeoutException.class);
        boolean aborted = false;
        for (FakeDevice.Received r; (r = device.received.poll(1, TimeUnit.SECONDS)) != null; ) {
            if (r.apdu() instanceof Apdu.Abort a && a.reason() == 10) { // tsm-timeout
                aborted = true;
                break;
            }
        }
        assertThat(aborted).isTrue();
        assertThat(hasEvent(DiagnosticEvent.Kind.SEGMENTATION_FAILURE)).isTrue();
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-DOS-003"})
    void reassemblyLengthIsBounded() throws Exception {
        client.close();
        // 480 x 2 = 960 octets at most; two segments of 600 octets exceed it.
        client = newClient(b -> b.limits(ClientLimits.builder().maxApduLengthAccepted(480).maxSegmentsAccepted(2)
                .build()));
        client.connect();
        device.handler = (d, from, req) -> {
            d.send(new Apdu.ComplexAck(true, true, req.invokeId(), 0, 2, req.serviceChoice(), new byte[600]), from);
            d.send(new Apdu.ComplexAck(true, false, req.invokeId(), 1, 2, req.serviceChoice(), new byte[600]), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOfSatisfying(BACnetAbortException.class,
                        e -> assertThat(e.reason()).isEqualTo(com.monindo.protocol.bacnet.AbortReason.BUFFER_OVERFLOW));
    }

    @Test
    @Requirement("SEC-LIFE-001")
    void closeReleasesOwnedResourcesOnly() throws Exception {
        client.close();
        java.util.concurrent.ScheduledExecutorService appScheduler =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        java.util.concurrent.ExecutorService appCallbacks = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            for (int i = 0; i < 5; i++) {
                BACnetClient c = newClient(b -> b.scheduler(appScheduler).callbackExecutor(appCallbacks));
                c.connect();
                InetSocketAddress bound = ((DefaultBACnetClient) c).localAddress();
                assertThat(await(c.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE))).isNotNull();
                c.close();
                // The port is released: it can be bound again.
                try (java.nio.channels.DatagramChannel ch = java.nio.channels.DatagramChannel.open()) {
                    ch.bind(bound);
                }
            }
            assertThat(appScheduler.isShutdown()).isFalse();
            assertThat(appCallbacks.isShutdown()).isFalse();
        } finally {
            appScheduler.shutdownNow();
            appCallbacks.shutdownNow();
        }
        // Library-owned threads end after close (daemon threads named bacnet-<n>).
        long before = liveLibraryThreads();
        for (int i = 0; i < 5; i++) {
            BACnetClient c = newClient(b -> { });
            c.connect();
            c.close();
        }
        for (int i = 0; i < 100 && liveLibraryThreads() > before; i++) {
            Thread.sleep(20);
        }
        assertThat(liveLibraryThreads()).isLessThanOrEqualTo(before);
        client = newClient(b -> { });
    }

    private static long liveLibraryThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.isAlive() && t.getName().startsWith("bacnet-")).count();
    }

    // ---- COV ----------------------------------------------------------------------------------------------------

    private static final class Collect implements Flow.Subscriber<CovNotification> {
        final LinkedBlockingQueue<CovNotification> items = new LinkedBlockingQueue<>();
        volatile Flow.Subscription subscription;
        volatile Throwable error;
        volatile boolean completed;

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(CovNotification item) {
            items.add(item);
        }

        @Override
        public void onError(Throwable t) {
            error = t;
        }

        @Override
        public void onComplete() {
            completed = true;
        }
    }

    private long waitForSubscription() throws InterruptedException {
        for (int i = 0; i < 250 && device.subscribeRequests.isEmpty(); i++) {
            Thread.sleep(20);
        }
        assertThat(device.subscribeRequests).isNotEmpty();
        Thread.sleep(50); // the SimpleACK reaches the client
        return device.subscribeRequests.get(0)[0];
    }

    private byte[] notification(long pid, ObjectIdentifier object, float value) {
        return CovCodec.encodeCovNotification(pid, device.deviceId, object, 60,
                List.of(PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                        new BACnetValue.Real(value))), 1476);
    }

    @Test
    @Requirement({"REQ-COV-005", "SEC-COV-001"})
    void covSubscriptionDeliversOnlyMatchingNotifications() throws Exception {
        Collect sub = new Collect();
        client.subscribeCov(DEVICE, AV1).subscribe(sub);
        long pid = waitForSubscription();
        assertThat(device.subscribeRequests.get(0)[2]).isEqualTo(300); // lifetime 5 min

        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION,
                notification(pid, AV1, 22f)), clientAddress());
        CovNotification n = sub.items.poll(5, TimeUnit.SECONDS);
        assertThat(n).isNotNull();
        assertThat(n.values().get(0).value()).isEqualTo(new BACnetValue.Real(22f));
        assertThat(n.confirmed()).isFalse();

        // Wrong process id, wrong object, wrong source: dropped.
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION,
                notification(pid + 1, AV1, 1f)), clientAddress());
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION,
                notification(pid, AI2, 1f)), clientAddress());
        try (FakeDevice spoofer = new FakeDevice(INSTANCE)) {
            spoofer.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION,
                    notification(pid, AV1, 1f)), clientAddress());
        }
        assertThat(sub.items.poll(300, TimeUnit.MILLISECONDS)).isNull();
        assertThat(client.statistics().covNotificationsDropped()).isEqualTo(3);
        assertThat(hasEvent(DiagnosticEvent.Kind.UNEXPECTED_COV_NOTIFICATION)).isTrue();

        // Cancelling the Flow subscription cancels the BACnet subscription.
        sub.subscription.cancel();
        for (int i = 0; i < 100 && device.subscriptions.get() != 0; i++) {
            Thread.sleep(20);
        }
        assertThat(device.subscriptions.get()).isZero();
        assertThat(client.statistics().activeSubscriptions()).isZero();
    }

    @Test
    @Requirement({"REQ-COV-009", "SEC-COV-001"})
    void confirmedNotificationIsAcknowledged() throws Exception {
        Collect sub = new Collect();
        client.subscribeCov(DEVICE, AV1, CovOptions.defaults().confirmed(true)).subscribe(sub);
        long pid = waitForSubscription();
        assertThat(device.subscribeRequests.get(0)[1]).isEqualTo(1);
        device.received.clear();
        device.send(new Apdu.ConfirmedRequest(false, false, false, 0, 5, 42, 0, 0,
                ServiceChoice.CONFIRMED_COV_NOTIFICATION, notification(pid, AV1, 5f)), clientAddress());
        assertThat(sub.items.poll(5, TimeUnit.SECONDS)).isNotNull();
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isEqualTo(new Apdu.SimpleAck(42, ServiceChoice.CONFIRMED_COV_NOTIFICATION));

        // Unknown subscription: Error services/unknown-subscription.
        device.send(new Apdu.ConfirmedRequest(false, false, false, 0, 5, 43, 0, 0,
                ServiceChoice.CONFIRMED_COV_NOTIFICATION, notification(pid + 7, AV1, 5f)), clientAddress());
        r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isInstanceOf(Apdu.Error.class);
    }

    @Test
    void subscriptionIsRenewedAndCompletedOnClose() throws Exception {
        Collect sub = new Collect();
        client.subscribeCov(DEVICE, AV1, CovOptions.defaults().lifetime(Duration.ofSeconds(10))).subscribe(sub);
        waitForSubscription();
        // Renewal at 80 % of the lifetime: 8 s.
        for (int i = 0; i < 600 && device.subscribeRequests.size() < 2; i++) {
            Thread.sleep(20);
        }
        assertThat(device.subscribeRequests).hasSizeGreaterThanOrEqualTo(2);
        assertThat(device.subscribeRequests.get(1)[0]).isEqualTo(device.subscribeRequests.get(0)[0]);
        client.close();
        for (int i = 0; i < 50 && !sub.completed; i++) {
            Thread.sleep(20);
        }
        assertThat(sub.completed).isTrue();
    }

    @Test
    void failedSubscriptionSignalsOnError() throws Exception {
        device.handler = (d, from, req) -> {
            d.error(from, req, ErrorClass.SERVICES.value(), ErrorCode.OTHER.value());
            return true;
        };
        Collect sub = new Collect();
        client.subscribeCov(DEVICE, AV1).subscribe(sub);
        for (int i = 0; i < 100 && sub.error == null; i++) {
            Thread.sleep(20);
        }
        assertThat(sub.error).isInstanceOf(BACnetErrorException.class);
    }

    // ---- inbound hardening --------------------------------------------------------------------------------------

    @Test
    @Requirement({"REQ-APDU-010", "SEC-IN-002"})
    void confirmedRequestsAreRejected() throws Exception {
        device.received.clear();
        device.send(new Apdu.ConfirmedRequest(false, false, false, 0, 5, 9, 0, 0, ServiceChoice.READ_PROPERTY,
                new byte[] {0x0C, 0x02, 0x00, 0x03, (byte) 0xE9, 0x19, 0x4D}), clientAddress());
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isEqualTo(new Apdu.Reject(9, 9));
    }

    @Test
    @Requirement({"REQ-BVLL-005", "SEC-IN-001"})
    void bvlcLengthMismatchIsDroppedSilently() throws Exception {
        device.received.clear();
        // Original-Unicast with a declared length of 4 but 9 octets: a confirmed request that must not be answered.
        device.sendRaw(new byte[] {(byte) 0x81, 0x0A, 0x00, 0x04, 0x01, 0x04, 0x00, 0x05, 0x01}, clientAddress());
        assertThat(device.received.poll(300, TimeUnit.MILLISECONDS)).isNull();
        assertThat(hasEvent(DiagnosticEvent.Kind.BVLC_LENGTH_MISMATCH)).isTrue();
    }

    @Test
    @Requirement("REQ-BVLL-001")
    void bbmdFunctionsAreNaked() throws Exception {
        device.received.clear();
        device.sendRaw(new byte[] {(byte) 0x81, 0x02, 0x00, 0x04}, clientAddress()); // Read-BDT
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r).isNotNull();
        assertThat(r.datagram()).containsExactly((byte) 0x81, 0x00, 0x00, 0x06, 0x00, 0x20);
    }
}
