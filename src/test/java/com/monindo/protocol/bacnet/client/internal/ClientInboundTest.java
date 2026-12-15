package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.client.ObjectLocation;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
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

/** Less common inbound paths of the client, over loopback. */
@Timeout(30)
class ClientInboundTest {

    private static final int INSTANCE = 2002;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(INSTANCE);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

    private FakeDevice device;
    private BACnetClient client;
    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(INSTANCE);
        device.put(AV1, PropertyIdentifier.PRESENT_VALUE.value(), new BACnetValue.Real(1f));
        client = build(ClientLimits.defaults());
        client.connect();
    }

    private BACnetClient build(ClientLimits limits) {
        return BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(300)).retries(0).resolveTimeout(Duration.ofMillis(400))
                .limits(limits).diagnosticListener(events::add).build();
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        assertThat(device.handlerFailures).isEmpty();
    }

    private InetSocketAddress clientAddress() {
        return ((DefaultBACnetClient) client).localAddress();
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        try {
            return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (Exception) e.getCause();
        }
    }

    private boolean eventually(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    private boolean hasEvent(DiagnosticEvent.Kind kind) throws InterruptedException {
        return eventually(() -> events.stream().anyMatch(e -> e.kind() == kind));
    }

    private static byte[] iAmNpdu(int instance) {
        ByteWriter w = new ByteWriter(32);
        w.u8(0x10).u8(0x00);
        ValueCodec.encode(w, new BACnetValue.ObjectId(ObjectIdentifier.of(ObjectType.DEVICE, instance)));
        ValueCodec.encode(w, new BACnetValue.Unsigned(480));
        ValueCodec.encode(w, new BACnetValue.Enumerated(3));
        ValueCodec.encode(w, new BACnetValue.Unsigned(7));
        return w.toByteArray();
    }

    @Test
    @Requirement("REQ-BIP-003")
    void forwardedIAmBindsTheOriginator() throws Exception {
        // Forwarded-NPDU from a "BBMD" (the fake device) naming 127.0.0.1:<device port> as originator.
        byte[] apdu = iAmNpdu(77);
        ByteWriter w = new ByteWriter(64);
        w.u8(0x81).u8(0x04).u16(10 + 2 + apdu.length).bytes(new byte[] {127, 0, 0, 1}).u16(device.port());
        w.u8(0x01).u8(0x00).bytes(apdu);
        device.sendRaw(w.toByteArray(), clientAddress());
        assertThat(eventually(() -> client.knownDevice(DeviceIdentifier.of(77)).isPresent())).isTrue();
        assertThat(client.knownDevice(DeviceIdentifier.of(77)).orElseThrow().address()).isEqualTo(device.address());
    }

    @Test
    @Requirement("REQ-BIP-006")
    void ownForwardedBroadcastIsIgnored() throws Exception {
        byte[] apdu = iAmNpdu(78);
        ByteWriter w = new ByteWriter(64);
        w.u8(0x81).u8(0x04).u16(10 + 2 + apdu.length).bytes(new byte[] {127, 0, 0, 1}).u16(clientAddress().getPort());
        w.u8(0x01).u8(0x00).bytes(apdu);
        device.sendRaw(w.toByteArray(), clientAddress());
        Thread.sleep(200);
        assertThat(client.knownDevice(DeviceIdentifier.of(78))).isEmpty();
        assertThat(client.statistics().datagramsDropped()).isPositive();
    }

    @Test
    @Requirement("REQ-NET-001")
    void networkMessagesAndRemoteDestinationsAreIgnored() throws Exception {
        device.received.clear();
        device.sendRaw(Hex.bytes("810a000801800000"), clientAddress()); // Who-Is-Router-To-Network
        // An I-Am addressed to remote network 9: not for this node.
        byte[] apdu = iAmNpdu(79);
        ByteWriter w = new ByteWriter(64);
        w.u8(0x81).u8(0x0A).u16(4 + 6 + apdu.length).u8(0x01).u8(0x20).u16(9).u8(0).u8(0xFF).bytes(apdu);
        device.sendRaw(w.toByteArray(), clientAddress());
        Thread.sleep(200);
        assertThat(device.received.poll()).isNull();
        assertThat(client.knownDevice(DeviceIdentifier.of(79))).isEmpty();
    }

    @Test
    void remoteSourceIsKeptInTheBinding() throws Exception {
        byte[] apdu = iAmNpdu(80);
        ByteWriter w = new ByteWriter(64);
        w.u8(0x81).u8(0x0A).u16(4 + 7 + apdu.length).u8(0x01).u8(0x08).u16(12).u8(2).u8(0xAA).u8(0xBB).bytes(apdu);
        device.sendRaw(w.toByteArray(), clientAddress());
        assertThat(eventually(() -> client.knownDevice(DeviceIdentifier.of(80)).isPresent())).isTrue();
        BACnetAddress a = client.knownDevice(DeviceIdentifier.of(80)).orElseThrow().address();
        assertThat(a.isRemote()).isTrue();
        assertThat(a.network()).isEqualTo(12);
        assertThat(a.mac()).containsExactly(0xAA, 0xBB);
    }

    @Test
    @Requirement({"REQ-TSM-003", "REQ-SEG-006"})
    void strayPdusAreIgnored() throws Exception {
        device.received.clear();
        device.send(new Apdu.Abort(true, 99, 1), clientAddress());
        device.send(new Apdu.SegmentAck(false, true, 98, 0, 1), clientAddress());
        device.send(new Apdu.ComplexAck(false, false, 97, 0, 0, 12, new byte[] {1}), clientAddress());
        assertThat(eventually(() -> client.statistics().unsolicitedResponses() >= 3)).isTrue();
        assertThat(device.received.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @Requirement("SEC-IN-002")
    void segmentedConfirmedRequestIsAborted() throws Exception {
        device.received.clear();
        device.send(new Apdu.ConfirmedRequest(true, true, false, 0, 5, 3, 0, 1, ServiceChoice.CONFIRMED_COV_NOTIFICATION,
                new byte[] {9}), clientAddress());
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isEqualTo(new Apdu.Abort(true, 3, 4));
    }

    @Test
    @Requirement({"REQ-APDU-011", "REQ-APDU-014", "REQ-APDU-015"})
    void malformedRequestsAreRejectedOrDropped() throws Exception {
        device.received.clear();
        device.send(new Apdu.ConfirmedRequest(false, false, false, 0, 5, 4, 0, 0,
                ServiceChoice.CONFIRMED_COV_NOTIFICATION, new byte[] {0x09}), clientAddress());
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isInstanceOf(Apdu.Reject.class);
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.I_AM, new byte[] {(byte) 0xC4, 1}), clientAddress());
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.WHO_IS, new byte[0]), clientAddress());
        device.send(new Apdu.UnconfirmedRequest(42, new byte[0]), clientAddress());
        assertThat(device.received.poll(200, TimeUnit.MILLISECONDS)).isNull();
        assertThat(hasEvent(DiagnosticEvent.Kind.MALFORMED_DATAGRAM)).isTrue();
    }

    @Test
    @Requirement({"SEC-DISC-001", "REQ-SEC-003"})
    void iAmFloodIsRateLimited() throws Exception {
        client.close();
        client = build(ClientLimits.builder().maxIAmPerSecond(5).build());
        client.connect();
        for (int i = 0; i < 40; i++) {
            device.send(new Apdu.UnconfirmedRequest(ServiceChoice.I_AM,
                    com.monindo.protocol.bacnet.apdu.DiscoveryCodec.encodeIAm(ObjectIdentifier.of(ObjectType.DEVICE, 100 + i),
                            480, 3, 1)), clientAddress());
        }
        assertThat(hasEvent(DiagnosticEvent.Kind.RATE_LIMITED)).isTrue();
        assertThat(client.statistics().devicesDiscovered()).isLessThan(40);
    }

    @Test
    @Requirement("REQ-DISC-004")
    void whoHasCollectsIHave() throws Exception {
        device.handler = null;
        CompletionStage<List<ObjectLocation>> byId = client.whoHas(AV1, Duration.ofMillis(400));
        Thread.sleep(50);
        ByteWriter w = new ByteWriter(64);
        ValueCodec.encode(w, new BACnetValue.ObjectId(device.deviceId));
        ValueCodec.encode(w, new BACnetValue.ObjectId(AV1));
        ValueCodec.encode(w, BACnetValue.CharacterString.of("Zone"));
        byte[] iHave = w.toByteArray();
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.I_HAVE, iHave), clientAddress());
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.I_HAVE, iHave), clientAddress()); // duplicate
        List<ObjectLocation> found = await(byId);
        assertThat(found).hasSize(1);
        assertThat(found.get(0).objectName()).isEqualTo("Zone");
        assertThat(found.get(0).device()).isEqualTo(DEVICE);

        CompletionStage<List<ObjectLocation>> byName = client.whoHas("Zone", Duration.ofMillis(300));
        Thread.sleep(50);
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.I_HAVE, iHave), clientAddress());
        assertThat(await(byName)).hasSize(1);
        assertThatThrownBy(() -> client.whoHas("x", Duration.ofMillis(1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Requirement("SEC-DOS-004")
    void concurrentDiscoveriesAreBounded() throws Exception {
        client.close();
        client = build(ClientLimits.builder().maxConcurrentDiscoveries(1).build());
        client.connect();
        CompletionStage<List<DiscoveredDevice>> first = client.discover(Duration.ofMillis(300));
        assertThatThrownBy(() -> await(client.discover(Duration.ofMillis(300))))
                .isInstanceOf(BACnetOverloadException.class);
        assertThat(await(first)).hasSize(1);
        assertThatThrownBy(() -> client.discover(10, 5, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void concurrentResolutionsShareOneWhoIs() throws Exception {
        CompletionStage<DiscoveredDevice> a = client.resolve(DEVICE);
        CompletionStage<DiscoveredDevice> b = client.resolve(DEVICE);
        assertThat(await(a)).isEqualTo(await(b));
        long whoIs = device.received.stream().filter(r -> r.apdu() instanceof Apdu.UnconfirmedRequest u
                && u.serviceChoice() == ServiceChoice.WHO_IS).count();
        assertThat(whoIs).isEqualTo(1);
    }

    @Test
    void complexAckWhereSimpleAckExpectedIsAProtocolError() throws Exception {
        device.handler = (d, from, req) -> {
            d.complexAck(from, req, new byte[] {1});
            return true;
        };
        assertThatThrownBy(() -> await(client.writeProperty(DEVICE, AV1,
                com.monindo.protocol.bacnet.PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                new BACnetValue.Real(2f)))).isInstanceOf(BACnetProtocolException.class);
        device.handler = (d, from, req) -> {
            d.complexAck(from, req, new byte[] {(byte) 0xFF});
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetProtocolException.class);
        device.handler = (d, from, req) -> {
            d.simpleAck(from, req);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetProtocolException.class);
    }

    @Test
    @Requirement("REQ-RP-002")
    void ackThatDoesNotEchoTheRequestIsRefused() throws Exception {
        device.handler = (d, from, req) -> {
            ByteWriter w = new ByteWriter(64);
            ValueCodec.writeContextObjectId(w, 0, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2));
            ValueCodec.writeContextUnsigned(w, 1, PropertyIdentifier.PRESENT_VALUE.value());
            com.monindo.protocol.bacnet.codec.TagCodec.writeOpening(w, 3);
            ValueCodec.encode(w, new BACnetValue.Real(1f));
            com.monindo.protocol.bacnet.codec.TagCodec.writeClosing(w, 3);
            d.complexAck(from, req, w.toByteArray());
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetProtocolException.class);
    }

    @Test
    void covSubscriptionsSurviveAReconnect() throws Exception {
        LinkedBlockingQueue<CovNotification> items = new LinkedBlockingQueue<>();
        client.subscribeCov(DEVICE, AV1).subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(CovNotification item) {
                items.add(item);
            }

            @Override
            public void onError(Throwable t) {
            }

            @Override
            public void onComplete() {
            }
        });
        assertThat(eventually(() -> device.subscribeRequests.size() == 1)).isTrue();
        client.disconnect();
        assertThat(client.statistics().activeSubscriptions()).isEqualTo(1);
        client.connect();
        assertThat(eventually(() -> device.subscribeRequests.size() == 2)).isTrue();
        assertThat(device.subscribeRequests.get(1)[0]).isEqualTo(device.subscribeRequests.get(0)[0]);
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-DOS-004"})
    void covSubscriptionsAreBounded() throws Exception {
        client.close();
        client = build(ClientLimits.builder().maxCovSubscriptionsPerDevice(1).build());
        client.connect();
        List<Throwable> errors = new CopyOnWriteArrayList<>();
        Flow.Subscriber<CovNotification> s = new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription sub) {
                sub.request(1);
            }

            @Override
            public void onNext(CovNotification item) {
            }

            @Override
            public void onError(Throwable t) {
                errors.add(t);
            }

            @Override
            public void onComplete() {
            }
        };
        client.subscribeCov(DEVICE, AV1).subscribe(s);
        client.subscribeCov(DEVICE, AV1).subscribe(s);
        assertThat(eventually(() -> !errors.isEmpty())).isTrue();
        assertThat(errors.get(0)).isInstanceOf(BACnetOverloadException.class);
    }
}
