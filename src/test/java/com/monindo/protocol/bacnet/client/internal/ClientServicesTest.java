package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.type.ChannelValue;
import com.monindo.protocol.bacnet.type.GroupChannelValue;
import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import com.monindo.protocol.bacnet.apdu.WriteGroupCodec;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ObjectManagementCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.apdu.ServiceCodec;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.client.ReceivedMessage;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import com.monindo.protocol.bacnet.type.AuditLogQueryParameters;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.AccessToken;
import com.monindo.protocol.bacnet.type.AuthTokenRequest;
import com.monindo.protocol.bacnet.type.AuthorizationConstraint;
import com.monindo.protocol.bacnet.type.DateTime;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuthResponse;
import com.monindo.protocol.bacnet.type.COVNotification;
import com.monindo.protocol.bacnet.type.COVNotificationMultipleRequest;
import com.monindo.protocol.bacnet.type.COVNotificationValue;
import com.monindo.protocol.bacnet.type.COVReference;
import com.monindo.protocol.bacnet.type.COVSubscriptionSpecification;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import com.monindo.protocol.bacnet.type.ListElementRequest;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.SubscribeCOVPropertyMultipleRequest;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The list element, message, life safety, audit and multiple COV calls of the client, against a fake device. */
@Timeout(30)
class ClientServicesTest {

    private static final int INSTANCE = 3003;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(INSTANCE);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final PropertyReference PRESENT = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
    private static final ObjectIdentifier DEVICE_OBJECT = ObjectIdentifier.of(ObjectType.DEVICE, INSTANCE);

    private FakeDevice device;
    private BACnetClient client;

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(INSTANCE);
        device.put(AV1, PropertyIdentifier.PRESENT_VALUE.value(), new BACnetValue.Real(1f));
        client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(500)).retries(0).build();
        client.connect();
        client.registerDevice(DEVICE, device.address());
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        assertThat(device.handlerFailures).isEmpty();
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        try {
            return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (Exception) e.getCause();
        }
    }

    private static <T> T decode(Datatype<T> type, byte[] parameters) throws Exception {
        return ServiceCodec.decode(type, parameters, DecodeLimits.DEFAULT);
    }

    private static <T> byte[] encode(Datatype<T> type, T value) {
        return ServiceCodec.encode(type, value, 1470);
    }

    private static BACnetValue.CharacterString text(String s) {
        return BACnetValue.CharacterString.of(s);
    }

    private static TextMessage message() {
        return new TextMessage(DEVICE_OBJECT, Optional.empty(), 0, text("hello"));
    }

    private static AuthRequest tokenRequest() {
        return new AuthRequest.OfTokenRequest(new AuthTokenRequest(1, List.of(2L), Optional.empty()));
    }

    private static AuthResponse token() {
        return new AuthResponse.OfTokenResponse(new AccessToken(1,
                new DateTime(new BACnetValue.Date(2026, 12, 13, 7), new BACnetValue.Time(12, 0, 0, 0)), List.of(2L),
                Optional.empty(), Optional.empty(), 3, new AuthorizationConstraint(0, 0), Optional.empty(), 4,
                new BACnetValue.OctetString(new byte[] {1})));
    }

    @Test
    @Requirement("REQ-SVC-001")
    void listElementsAreSentAndTheFailedElementIsReported() throws Exception {
        List<ListElementRequest> seen = new ArrayList<>();
        device.handler = (d, from, c) -> {
            seen.add(decode(ListElementRequest.TYPE, c.parameters()));
            if (c.serviceChoice() == ServiceChoice.ADD_LIST_ELEMENT) {
                d.simpleAck(from, c);
            } else {
                d.send(new Apdu.Error(c.invokeId(), c.serviceChoice(), ObjectManagementCodec.encodeCreateObjectError(
                        new BACnetError(ErrorClass.SERVICES, ErrorCode.LIST_ELEMENT_NOT_FOUND), 2)), from);
            }
            return true;
        };
        BACnetValue one = new BACnetValue.Unsigned(1);
        await(client.addListElement(DEVICE, AV1, PRESENT, one));
        assertThatThrownBy(() -> await(client.removeListElement(DEVICE, AV1,
                PropertyReference.of(PropertyIdentifier.PRESENT_VALUE, 2), one)))
                .isInstanceOfSatisfying(BACnetErrorException.class, e -> {
                    assertThat(e.error().errorCode()).isEqualTo(ErrorCode.LIST_ELEMENT_NOT_FOUND);
                    assertThat(e.firstFailedElement()).hasValue(2);
                });
        assertThat(seen).containsExactly(
                new ListElementRequest(AV1, PropertyIdentifier.PRESENT_VALUE, Optional.empty(), one),
                new ListElementRequest(AV1, PropertyIdentifier.PRESENT_VALUE, Optional.of(2L), one));
    }

    @Test
    @Requirement({"REQ-SVC-002", "REQ-SVC-007"})
    void confirmedServicesGetTheirAnswers() throws Exception {
        AuditLogQueryAck log = new AuditLogQueryAck(ObjectIdentifier.of(ObjectType.AUDIT_LOG, 1), List.of(), true);
        device.handler = (d, from, c) -> {
            switch (c.serviceChoice()) {
                case ServiceChoice.CONFIRMED_PRIVATE_TRANSFER -> {
                    PrivateTransfer request = decode(PrivateTransfer.TYPE, c.parameters());
                    d.complexAck(from, c, encode(PrivateTransfer.TYPE, new PrivateTransfer(request.vendorId(),
                            request.serviceNumber() == 1 ? 1 : 99, Optional.of(new BACnetValue.Unsigned(5)))));
                }
                case ServiceChoice.AUDIT_LOG_QUERY -> d.complexAck(from, c, encode(AuditLogQueryAck.TYPE, log));
                case ServiceChoice.AUTH_REQUEST -> d.complexAck(from, c,
                        encode(AuthResponse.TYPE, token()));
                default -> d.simpleAck(from, c);
            }
            return true;
        };
        assertThat(await(client.privateTransfer(DEVICE, new PrivateTransfer(999, 1, Optional.empty())))
                .parameters()).contains(new BACnetValue.Unsigned(5));
        assertThatThrownBy(() -> await(client.privateTransfer(DEVICE, new PrivateTransfer(999, 2, Optional.empty()))))
                .isInstanceOf(BACnetProtocolException.class);
        AuditLogQueryRequest query = new AuditLogQueryRequest(log.auditLog(),
                new AuditLogQueryParameters.Unknown(new BACnetValue.Unsigned(1)), Optional.empty(), 10);
        assertThat(await(client.auditLogQuery(DEVICE, query))).isEqualTo(log);
        assertThat(await(client.authRequest(DEVICE, tokenRequest())))
                    .isEqualTo(token());
        await(client.textMessage(DEVICE, message()));
        await(client.lifeSafetyOperation(DEVICE,
                new LifeSafetyOperationRequest(1, text("operator"), 1, Optional.empty())));
        await(client.auditNotification(DEVICE, new AuditNotificationRequest(List.of())));
    }

    @Test
    @Requirement({"REQ-SVC-003", "REQ-SVC-005", "REQ-SVC-008"})
    void unconfirmedServicesAreSent() throws Exception {
        WriteGroupRequest group = new WriteGroupRequest(1, 8, List.of(), Optional.empty());
        await(client.sendPrivateTransfer(DEVICE, new PrivateTransfer(999, 1, Optional.empty())));
        await(client.sendTextMessage(DEVICE, message()));
        await(client.writeGroup(DEVICE, group));
        await(client.sendAuditNotification(DEVICE, new AuditNotificationRequest(List.of())));
        await(client.broadcastWriteGroup(group));
        await(client.broadcastWhoAmI(new WhoAmIRequest(999, text("m"), text("s"))));
        await(client.broadcastYouAre(new YouAreRequest(999, text("m"), text("s"), Optional.of(DEVICE_OBJECT),
                Optional.empty())));
        List<Integer> services = new ArrayList<>();
        while (services.size() < 7) {
            FakeDevice.Received r = device.received.poll(3, TimeUnit.SECONDS);
            assertThat(r).isNotNull();
            if (r.apdu() instanceof Apdu.UnconfirmedRequest u) {
                services.add(u.serviceChoice());
            }
        }
        assertThat(services).containsExactlyInAnyOrder(ServiceChoice.UNCONFIRMED_PRIVATE_TRANSFER,
                ServiceChoice.UNCONFIRMED_TEXT_MESSAGE, ServiceChoice.WRITE_GROUP, ServiceChoice.WRITE_GROUP,
                ServiceChoice.UNCONFIRMED_AUDIT_NOTIFICATION, ServiceChoice.WHO_AM_I, ServiceChoice.YOU_ARE);
    }

    private static final class Collector<T> implements Flow.Subscriber<T> {
        final BlockingQueue<T> items = new LinkedBlockingQueue<>();
        Flow.Subscription subscription;

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(T item) {
            items.add(item);
        }

        @Override
        public void onError(Throwable t) {
        }

        @Override
        public void onComplete() {
        }
    }

    private InetSocketAddress clientAddress() {
        return ((DefaultBACnetClient) client).localAddress();
    }

    /** The next answer the client sends to the device. */
    private Apdu answer() throws InterruptedException {
        FakeDevice.Received r;
        while ((r = device.received.poll(3, TimeUnit.SECONDS)) != null) {
            if (!(r.apdu() instanceof Apdu.UnconfirmedRequest) && !(r.apdu() instanceof Apdu.ConfirmedRequest)) {
                return r.apdu();
            }
        }
        return null;
    }

    private void confirmedFromDevice(int invokeId, int service, byte[] params) throws Exception {
        device.send(new Apdu.ConfirmedRequest(false, false, false, 0, 5, invokeId, 0, 0, service, params),
                clientAddress());
    }

    @Test
    @Requirement({"REQ-SVC-003", "REQ-SVC-009"})
    void messagesFromDevicesReachTheSubscriber() throws Exception {
        confirmedFromDevice(1, ServiceChoice.CONFIRMED_TEXT_MESSAGE, encode(TextMessage.TYPE, message()));
        assertThat(answer()).isInstanceOf(Apdu.Reject.class); // nobody listens

        Collector<ReceivedMessage> messages = new Collector<>();
        client.receivedMessages().subscribe(messages);
        confirmedFromDevice(2, ServiceChoice.CONFIRMED_TEXT_MESSAGE, encode(TextMessage.TYPE, message()));
        assertThat(answer()).isEqualTo(new Apdu.SimpleAck(2, ServiceChoice.CONFIRMED_TEXT_MESSAGE));
        ReceivedMessage received = messages.items.poll(3, TimeUnit.SECONDS);
        assertThat(received.content()).isEqualTo(message());
        assertThat(received.confirmed()).isTrue();

        confirmedFromDevice(3, ServiceChoice.CONFIRMED_PRIVATE_TRANSFER,
                encode(PrivateTransfer.TYPE, new PrivateTransfer(999, 1, Optional.empty())));
        assertThat(answer()).isInstanceOf(Apdu.ComplexAck.class);
        // The ack goes out before the subscriber gets the message: wait for each one, do not clear the queue.
        assertThat(messages.items.poll(3, TimeUnit.SECONDS).content())
                .isEqualTo(new PrivateTransfer(999, 1, Optional.empty()));
        confirmedFromDevice(4, ServiceChoice.CONFIRMED_AUDIT_NOTIFICATION,
                encode(AuditNotificationRequest.TYPE, new AuditNotificationRequest(List.of())));
        assertThat(answer()).isInstanceOf(Apdu.SimpleAck.class);
        assertThat(messages.items.poll(3, TimeUnit.SECONDS).content())
                .isEqualTo(new AuditNotificationRequest(List.of()));
        confirmedFromDevice(5, ServiceChoice.CONFIRMED_TEXT_MESSAGE, new byte[] {0x09, 0x01});
        assertThat(answer()).isInstanceOf(Apdu.Reject.class);

        WhoAmIRequest who = new WhoAmIRequest(999, text("m"), text("s"));
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.WHO_AM_I, encode(WhoAmIRequest.TYPE, who)),
                clientAddress());
        ReceivedMessage unconfirmed = messages.items.poll(3, TimeUnit.SECONDS);
        assertThat(unconfirmed.content()).isEqualTo(who);
        assertThat(unconfirmed.confirmed()).isFalse();
        for (Object[] sent : new Object[][] {
            {ServiceChoice.UNCONFIRMED_TEXT_MESSAGE, encode(TextMessage.TYPE, message())},
            {ServiceChoice.UNCONFIRMED_PRIVATE_TRANSFER,
                    encode(PrivateTransfer.TYPE, new PrivateTransfer(999, 1, Optional.empty()))},
            {ServiceChoice.WRITE_GROUP,
                    encode(WriteGroupRequest.TYPE, new WriteGroupRequest(1, 8, List.of(), Optional.empty()))},
            {ServiceChoice.YOU_ARE, encode(YouAreRequest.TYPE,
                    new YouAreRequest(999, text("m"), text("s"), Optional.empty(), Optional.empty()))},
            {ServiceChoice.UNCONFIRMED_AUDIT_NOTIFICATION,
                    encode(AuditNotificationRequest.TYPE, new AuditNotificationRequest(List.of()))}}) {
            device.send(new Apdu.UnconfirmedRequest((int) sent[0], (byte[]) sent[1]), clientAddress());
            assertThat(messages.items.poll(3, TimeUnit.SECONDS)).isNotNull();
        }
    }

    @Test
    @Requirement("REQ-SVC-011")
    void otherWriteGroupLayoutsAreSentOnRequestAndReceivedOnlyWhenAccepted() throws Exception {
        WriteGroupRequest group = new WriteGroupRequest(1, 8,
                List.of(new GroupChannelValue(2, new ChannelValue.OfReal(1.5f), Optional.empty())), Optional.empty());
        WriteGroupLayout layout = WriteGroupLayout.PRIORITY_FIRST_TAGGED_VALUE;
        byte[] other = WriteGroupCodec.encode(group, layout, 1470);
        for (boolean accept : new boolean[] {false, true}) {
            List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
            client.close();
            client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                    .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                    .diagnosticListener(events::add).acceptNonStandardWriteGroup(accept).build();
            client.connect();
            client.registerDevice(DEVICE, device.address());
            device.received.clear();
            await(client.writeGroup(DEVICE, group, layout));
            await(client.broadcastWriteGroup(group, layout));
            for (int i = 0; i < 2; i++) {
                FakeDevice.Received r = device.received.poll(3, TimeUnit.SECONDS);
                assertThat(((Apdu.UnconfirmedRequest) r.apdu()).parameters()).isEqualTo(other);
            }
            Collector<ReceivedMessage> messages = new Collector<>();
            client.receivedMessages().subscribe(messages);
            device.send(new Apdu.UnconfirmedRequest(ServiceChoice.WRITE_GROUP, other), clientAddress());
            ReceivedMessage received = messages.items.poll(accept ? 3000 : 500, TimeUnit.MILLISECONDS);
            if (accept) {
                assertThat(received.content()).isEqualTo(group);
            } else {
                assertThat(received).isNull();
            }
            Thread.sleep(100); // diagnostic events are delivered on the callback executor
            assertThat(events).filteredOn(e -> e.kind() == DiagnosticEvent.Kind.NON_STANDARD_ENCODING)
                    .hasSize(accept ? 3 : 2);
            assertThat(events).filteredOn(e -> e.kind() == DiagnosticEvent.Kind.MALFORMED_DATAGRAM)
                    .hasSize(accept ? 0 : 1);
        }
    }

    @Test
    @Requirement("SEC-IN-002")
    void aMessageFloodIsRateLimited() throws Exception {
        client.close();
        client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .limits(ClientLimits.builder().maxEventNotificationsPerSecond(1).build()).build();
        client.connect();
        Collector<ReceivedMessage> messages = new Collector<>();
        client.receivedMessages().subscribe(messages);
        for (int i = 0; i < 10; i++) {
            device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_TEXT_MESSAGE,
                    encode(TextMessage.TYPE, message())), clientAddress());
            confirmedFromDevice(20 + i, ServiceChoice.CONFIRMED_TEXT_MESSAGE, encode(TextMessage.TYPE, message()));
        }
        Thread.sleep(300);
        assertThat(messages.items.size()).isBetween(1, 4);
    }

    @Test
    @Requirement("REQ-SVC-006")
    void aMultipleSubscriptionDeliversItsNotificationsAndIsCancelled() throws Exception {
        BlockingQueue<SubscribeCOVPropertyMultipleRequest> requests = new LinkedBlockingQueue<>();
        device.handler = (d, from, c) -> {
            requests.add(decode(SubscribeCOVPropertyMultipleRequest.TYPE, c.parameters()));
            d.simpleAck(from, c);
            return true;
        };
        Collector<CovNotification> values = new Collector<>();
        client.subscribeCovMultiple(DEVICE,
                List.of(new COVSubscriptionSpecification(AV1,
                        List.of(new COVReference(PRESENT, Optional.empty(), false)))),
                CovOptions.defaults().confirmed(true)).subscribe(values);
        SubscribeCOVPropertyMultipleRequest subscribed = requests.poll(3, TimeUnit.SECONDS);
        assertThat(subscribed.issueConfirmedNotifications()).contains(true);
        long process = subscribed.subscriberProcessIdentifier();
        Thread.sleep(100); // the acknowledgement establishes the subscription
        COVNotification object = new COVNotification(AV1, List.of(
                new COVNotificationValue(PropertyIdentifier.PRESENT_VALUE, Optional.empty(),
                        new BACnetValue.Real(7f), Optional.empty()),
                new COVNotificationValue(PropertyIdentifier.OBJECT_LIST, Optional.of(1L),
                        new BACnetValue.Unsigned(3), Optional.empty())));
        byte[] params = encode(COVNotificationMultipleRequest.TYPE, new COVNotificationMultipleRequest(process,
                DEVICE_OBJECT, 60, Optional.empty(), List.of(object, new COVNotification(
                        ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 9), List.of()))));
        confirmedFromDevice(7, ServiceChoice.CONFIRMED_COV_NOTIFICATION_MULTIPLE, params);
        assertThat(answer()).isEqualTo(new Apdu.SimpleAck(7, ServiceChoice.CONFIRMED_COV_NOTIFICATION_MULTIPLE));
        CovNotification notification = values.items.poll(3, TimeUnit.SECONDS);
        assertThat(notification.object()).isEqualTo(AV1);
        assertThat(notification.values()).extracting(v -> v.value())
                .containsExactly(new BACnetValue.Real(7f), new BACnetValue.Unsigned(3));
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION_MULTIPLE, params),
                clientAddress());
        assertThat(values.items.poll(3, TimeUnit.SECONDS).confirmed()).isFalse();
        confirmedFromDevice(8, ServiceChoice.CONFIRMED_COV_NOTIFICATION_MULTIPLE,
                encode(COVNotificationMultipleRequest.TYPE, new COVNotificationMultipleRequest(process + 1,
                        DEVICE_OBJECT, 60, Optional.empty(), List.of(object))));
        assertThat(answer()).isInstanceOf(Apdu.Error.class);
        values.subscription.cancel();
        SubscribeCOVPropertyMultipleRequest cancel = requests.poll(3, TimeUnit.SECONDS);
        assertThat(cancel.lifetime()).isEmpty();
        assertThat(cancel.issueConfirmedNotifications()).isEmpty();
    }

    @Test
    @Requirement("REQ-SVC-010")
    void propertiesAreReadAndWrittenTyped() throws Exception {
        assertThat(await(client.readProperty(DEVICE, AV1, PRESENT, Datatypes.REAL))).isEqualTo(1f);
        await(client.writeProperty(DEVICE, AV1, PRESENT, Datatypes.REAL, 3f, Priority.of(8)));
        assertThat(device.get(AV1, PropertyIdentifier.PRESENT_VALUE.value())).isEqualTo(new BACnetValue.Real(3f));
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PRESENT, Datatypes.UNSIGNED)))
                .isInstanceOf(BACnetProtocolException.class);
    }
}
