package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.EventNotification;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Receiving ConfirmedEventNotification and UnconfirmedEventNotification over loopback. */
@Timeout(30)
class ClientEventNotificationTest {

    private static final int INSTANCE = 3003;
    private static final ObjectIdentifier DEVICE_OID = ObjectIdentifier.of(ObjectType.DEVICE, INSTANCE);
    private static final ObjectIdentifier AV3 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 3);

    private FakeDevice device;
    private BACnetClient client;
    private final List<DiagnosticEvent> diagnostics = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(INSTANCE);
        client = build(ClientLimits.defaults());
        client.connect();
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        assertThat(device.handlerFailures).isEmpty();
    }

    private BACnetClient build(ClientLimits limits) {
        return BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(300)).retries(0).resolveTimeout(Duration.ofMillis(400))
                .limits(limits).diagnosticListener(diagnostics::add).build();
    }

    private void rebuild(ClientLimits limits) throws Exception {
        client.close();
        client = build(limits);
        client.connect();
    }

    private InetSocketAddress clientAddress() {
        return ((DefaultBACnetClient) client).localAddress();
    }

    private static boolean eventually(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 150; i++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    private static AlarmEventCodec.EventNotificationData notification(long processId) {
        return new AlarmEventCodec.EventNotificationData(processId, DEVICE_OID, AV3,
                new TimeStamp.OfSequenceNumber(12), 7, 100, EventType.OUT_OF_RANGE,
                BACnetValue.CharacterString.of("high limit"), NotifyType.ALARM, true, EventState.NORMAL,
                EventState.HIGH_LIMIT, List.of(new BACnetValue.Constructed(5, List.of(
                        new BACnetValue.Constructed(0, List.of(new BACnetValue.Real(150f)))))));
    }

    private static byte[] params(long processId) {
        return AlarmEventCodec.encodeEventNotification(notification(processId), 256);
    }

    private void sendConfirmed(int invokeId, byte[] params) throws Exception {
        device.send(new Apdu.ConfirmedRequest(false, false, false, 0, 5, invokeId, 0, 0,
                ServiceChoice.CONFIRMED_EVENT_NOTIFICATION, params), clientAddress());
    }

    private void sendUnconfirmed(byte[] params) throws Exception {
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION, params),
                clientAddress());
    }

    /** A subscriber that requests everything and records what it gets. */
    private static final class Recorder implements Flow.Subscriber<EventNotification> {
        final BlockingQueue<EventNotification> items = new LinkedBlockingQueue<>();
        final BlockingQueue<Throwable> errors = new LinkedBlockingQueue<>();
        final CountDownLatch completed = new CountDownLatch(1);
        final CountDownLatch subscribed = new CountDownLatch(1);
        final long demand;
        volatile Flow.Subscription subscription;

        Recorder(long demand) {
            this.demand = demand;
        }

        Recorder() {
            this(Long.MAX_VALUE);
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            subscribed.countDown();
            if (demand > 0) {
                s.request(demand);
            }
        }

        @Override
        public void onNext(EventNotification item) {
            items.add(item);
        }

        @Override
        public void onError(Throwable t) {
            errors.add(t);
        }

        @Override
        public void onComplete() {
            completed.countDown();
        }
    }

    private Recorder listen() throws InterruptedException {
        Recorder r = new Recorder();
        client.eventNotifications().subscribe(r);
        assertThat(r.subscribed.await(5, TimeUnit.SECONDS)).isTrue();
        return r;
    }

    @Test
    @Requirement({"REQ-APDU-010", "SEC-IN-002", "SEC-EVT-001"})
    void confirmedNotificationIsRejectedWhileNobodyListens() throws Exception {
        device.received.clear();
        sendConfirmed(11, params(1));
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isEqualTo(new Apdu.Reject(11, (int) RejectReason.UNRECOGNIZED_SERVICE.value()));
        assertThat(client.statistics().eventNotifications()).isZero();
    }

    @Test
    @Requirement("SEC-EVT-001")
    void unconfirmedNotificationIsIgnoredWhileNobodyListens() throws Exception {
        device.received.clear();
        sendUnconfirmed(params(1));
        assertThat(device.received.poll(300, TimeUnit.MILLISECONDS)).isNull();
        assertThat(client.statistics().eventNotifications()).isZero();
    }

    @Test
    @Requirement("SEC-EVT-001")
    void confirmedNotificationIsDeliveredThenAcknowledged() throws Exception {
        Recorder rec = listen();
        device.received.clear();
        sendConfirmed(12, params(4_000_000_000L));
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isEqualTo(new Apdu.SimpleAck(12, ServiceChoice.CONFIRMED_EVENT_NOTIFICATION));

        EventNotification n = rec.items.poll(5, TimeUnit.SECONDS);
        assertThat(n).isNotNull();
        assertThat(n.confirmed()).isTrue();
        assertThat(n.source().socketAddress().getPort()).isEqualTo(device.port());
        assertThat(n.processIdentifier()).isEqualTo(4_000_000_000L);
        assertThat(n.initiatingDevice()).isEqualTo(DeviceIdentifier.of(INSTANCE));
        assertThat(n.eventObject()).isEqualTo(AV3);
        assertThat(n.timeStamp()).isEqualTo(new TimeStamp.OfSequenceNumber(12));
        assertThat(n.notificationClass()).isEqualTo(7);
        assertThat(n.priority()).isEqualTo(100);
        assertThat(n.eventType()).isEqualTo(EventType.OUT_OF_RANGE);
        assertThat(n.messageText()).isEqualTo("high limit");
        assertThat(n.notifyType()).isEqualTo(NotifyType.ALARM);
        assertThat(n.ackRequired()).isTrue();
        assertThat(n.fromState()).isEqualTo(EventState.NORMAL);
        assertThat(n.toState()).isEqualTo(EventState.HIGH_LIMIT);
        assertThat(n.eventValues()).isEqualTo(notification(1).eventValues());
        assertThat(client.statistics().eventNotifications()).isEqualTo(1);
    }

    @Test
    @Requirement("SEC-EVT-001")
    void unconfirmedNotificationIsDelivered() throws Exception {
        Recorder rec = listen();
        AlarmEventCodec.EventNotificationData minimal = new AlarmEventCodec.EventNotificationData(2, DEVICE_OID,
                AV3, new TimeStamp.OfSequenceNumber(1), 7, 200, EventType.CHANGE_OF_STATE, null,
                NotifyType.ACK_NOTIFICATION, null, null, EventState.NORMAL, null);
        device.received.clear();
        sendUnconfirmed(AlarmEventCodec.encodeEventNotification(minimal, 128));
        EventNotification n = rec.items.poll(5, TimeUnit.SECONDS);
        assertThat(n).isNotNull();
        assertThat(n.confirmed()).isFalse();
        assertThat(n.messageText()).isNull();
        assertThat(n.ackRequired()).isNull();
        assertThat(n.fromState()).isNull();
        assertThat(n.eventValues()).isEmpty();
        assertThat(device.received.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    @Requirement({"REQ-APDU-011", "REQ-APDU-015", "SEC-IN-003", "SEC-EVT-001"})
    void malformedNotificationsAreRejectedOrDropped() throws Exception {
        Recorder rec = listen();
        device.received.clear();
        byte[] truncated = java.util.Arrays.copyOf(params(1), 9);
        sendConfirmed(13, truncated);
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isInstanceOf(Apdu.Reject.class);
        assertThat(((Apdu.Reject) r.apdu()).invokeId()).isEqualTo(13);
        sendUnconfirmed(truncated);
        assertThat(device.received.poll(200, TimeUnit.MILLISECONDS)).isNull();
        assertThat(eventually(() -> client.statistics().eventNotificationsDropped() >= 2)).isTrue();
        assertThat(rec.items).isEmpty();
        // Diagnostics name the service and the reason, never the peer's octets.
        assertThat(diagnostics).filteredOn(e -> e.kind() == DiagnosticEvent.Kind.MALFORMED_DATAGRAM)
                .isNotEmpty()
                .allSatisfy(e -> assertThat(e.toString()).doesNotContain("high limit"));
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-EVT-001"})
    void notificationFloodIsRateLimited() throws Exception {
        rebuild(ClientLimits.builder().maxEventNotificationsPerSecond(5).build());
        Recorder rec = listen();
        device.received.clear();
        for (int i = 0; i < 40; i++) {
            sendConfirmed(i, params(i));
        }
        assertThat(eventually(() -> diagnostics.stream()
                .anyMatch(e -> e.kind() == DiagnosticEvent.Kind.RATE_LIMITED))).isTrue();
        assertThat(eventually(() -> client.statistics().eventNotificationsDropped() > 0)).isTrue();
        Thread.sleep(200);
        long delivered = client.statistics().eventNotifications();
        assertThat(delivered).isLessThan(40);
        assertThat(rec.items).hasSizeLessThan(40);
        // Only the notifications let through are acknowledged; the others get no answer, so the device retries.
        int acks = 0;
        for (FakeDevice.Received r; (r = device.received.poll(100, TimeUnit.MILLISECONDS)) != null; ) {
            if (r.apdu() instanceof Apdu.SimpleAck) {
                acks++;
            }
        }
        assertThat(acks).isEqualTo((int) delivered);
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-EVT-001"})
    void slowSubscriberLosesTheOldestNotifications() throws Exception {
        rebuild(ClientLimits.builder().notificationBufferSize(2).overflowPolicy(OverflowPolicy.DROP_OLDEST).build());
        Recorder slow = new Recorder(0);
        client.eventNotifications().subscribe(slow);
        assertThat(slow.subscribed.await(5, TimeUnit.SECONDS)).isTrue();
        for (int i = 1; i <= 5; i++) {
            sendUnconfirmed(params(i));
        }
        assertThat(eventually(() -> client.statistics().eventNotifications() == 5)).isTrue();
        assertThat(eventually(() -> client.statistics().eventNotificationsDropped() == 3)).isTrue();
        slow.subscription.request(10);
        assertThat(slow.items.poll(5, TimeUnit.SECONDS).processIdentifier()).isEqualTo(4);
        assertThat(slow.items.poll(5, TimeUnit.SECONDS).processIdentifier()).isEqualTo(5);
    }

    @Test
    @Requirement({"REQ-SEC-003", "SEC-EVT-001"})
    void failPolicySignalsOverload() throws Exception {
        rebuild(ClientLimits.builder().notificationBufferSize(1).overflowPolicy(OverflowPolicy.FAIL).build());
        Recorder slow = new Recorder(0);
        client.eventNotifications().subscribe(slow);
        assertThat(slow.subscribed.await(5, TimeUnit.SECONDS)).isTrue();
        sendUnconfirmed(params(1));
        sendUnconfirmed(params(2));
        assertThat(eventually(() -> client.statistics().eventNotificationsDropped() >= 1)).isTrue();
        slow.subscription.request(1);
        assertThat(slow.errors.poll(5, TimeUnit.SECONDS)).isInstanceOf(BACnetOverloadException.class);
    }

    @Test
    @Requirement("SEC-EVT-001")
    void cancelledSubscriberStopsTheIntake() throws Exception {
        Recorder rec = listen();
        rec.subscription.cancel();
        device.received.clear();
        sendConfirmed(20, params(1));
        FakeDevice.Received r = device.received.poll(5, TimeUnit.SECONDS);
        assertThat(r.apdu()).isEqualTo(new Apdu.Reject(20, (int) RejectReason.UNRECOGNIZED_SERVICE.value()));
        assertThat(rec.items).isEmpty();
    }

    @Test
    @Requirement("SEC-LIFE-001")
    void closeCompletesTheSubscribersAndLateOnesGetAnError() throws Exception {
        Recorder rec = listen();
        client.close();
        assertThat(rec.completed.await(5, TimeUnit.SECONDS)).isTrue();
        Recorder late = new Recorder();
        client.eventNotifications().subscribe(late);
        assertThat(late.errors.poll(5, TimeUnit.SECONDS)).isInstanceOf(BACnetClosedException.class);
    }
}
