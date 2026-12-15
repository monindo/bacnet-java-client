package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.apdu.ApduParams;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientState;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.sctest.TestPki;
import com.monindo.protocol.bacnet.sctest.TestScHub;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.transport.sc.ScLink;
import com.monindo.protocol.bacnet.transport.sc.ScSettings;
import com.monindo.protocol.bacnet.transport.sc.ScTls;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The client as a BACnet/SC node: a real client and a device node, both connected to a hub. */
@Timeout(60)
class ClientSecureConnectTest {

    private static final TestPki PKI = TestPki.shared();
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(1001);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final long PV = PropertyIdentifier.PRESENT_VALUE.value();
    private static SSLContext deviceTls;

    private final List<AutoCloseable> toClose = new ArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    @BeforeAll
    static void credentials() throws Exception {
        TestPki.Identity id = PKI.valid("device");
        deviceTls = ScTls.context(id.cert(), id.key(), List.of(PKI.ca()), null, null);
    }

    @AfterEach
    void tearDown() {
        for (int i = toClose.size() - 1; i >= 0; i--) {
            try {
                toClose.get(i).close();
            } catch (Exception e) {
                // best effort
            }
        }
        scheduler.shutdownNow();
    }

    private <T extends AutoCloseable> T track(T t) {
        toClose.add(t);
        return t;
    }

    private static SecureConnect.Builder settingsFor(int port, String name) {
        TestPki.Identity id = PKI.valid(name);
        return SecureConnect.builder(URI.create("wss://127.0.0.1:" + port), UUID.randomUUID())
                .credentials(id.cert(), id.key(), List.of(PKI.ca()))
                .heartbeat(Duration.ofSeconds(60));
    }

    private BACnetClient client(SecureConnect settings) {
        BACnetClient c = track(BACnetClient.builder().secureConnect(settings).apduTimeout(Duration.ofMillis(800))
                .retries(1).resolveTimeout(Duration.ofSeconds(1)).build());
        return c;
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        try {
            return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (Exception) e.getCause();
        }
    }

    // ---- a device node on the hub -------------------------------------------------------------------------------

    /** A BACnet device reachable over BACnet/SC: Who-Is, ReadProperty, WriteProperty and SubscribeCOV. */
    private final class DeviceNode implements ScLink.Receiver, ScLink.Events {
        final ScLink link;
        final AtomicReference<Object> av1 = new AtomicReference<>(new BACnetValue.Real(21.5f));
        final LinkedBlockingQueue<BACnetAddress> subscribers = new LinkedBlockingQueue<>();
        final LinkedBlockingQueue<long[]> subscribes = new LinkedBlockingQueue<>();

        DeviceNode(int hubPort) throws Exception {
            ScSettings s = ScSettings.from(settingsFor(hubPort, "device").build());
            link = track(new ScLink(s, this, this, Thread.ofPlatform().daemon().factory(), scheduler)).start();
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (link.hubStatus() == 0 && System.nanoTime() < end) {
                Thread.sleep(20);
            }
        }

        @Override
        public void onFrame(byte[] datagram, int length, BACnetAddress source) {
            try {
                Bvlc bvlc = BvlcCodec.decode(datagram, length);
                ByteReader r = new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength());
                Npdu npdu = NpduCodec.decode(r);
                if (npdu.isNetworkMessage()) {
                    return;
                }
                Apdu apdu = ApduCodec.decode(r);
                if (apdu instanceof Apdu.UnconfirmedRequest u && u.serviceChoice() == ServiceChoice.WHO_IS) {
                    link.send(Frames.unicast(source, false, new Apdu.UnconfirmedRequest(ServiceChoice.I_AM,
                            DiscoveryCodec.encodeIAm(ObjectIdentifier.of(ObjectType.DEVICE, 1001), 1476, 3, 999))), source);
                } else if (apdu instanceof Apdu.ConfirmedRequest c) {
                    serve(source, c);
                }
            } catch (Exception e) {
                // a test device ignores what it cannot parse
            }
        }

        private void serve(BACnetAddress from, Apdu.ConfirmedRequest c) throws Exception {
            ParamReader p = new ParamReader(c.parameters(), DecodeLimits.DEFAULT);
            switch (c.serviceChoice()) {
                case ServiceChoice.READ_PROPERTY -> {
                    ObjectIdentifier object = p.contextObjectId(0, "object");
                    long property = p.contextEnumerated(1, "property");
                    if (!object.equals(AV1) || property != PV) {
                        ByteWriter w = new ByteWriter(16);
                        ValueCodec.writeUnsigned(w, 9, false, 2);
                        ValueCodec.writeUnsigned(w, 9, false, 32);
                        reply(from, new Apdu.Error(c.invokeId(), c.serviceChoice(), w.toByteArray()));
                        return;
                    }
                    ByteWriter w = new ByteWriter(64);
                    ValueCodec.writeContextObjectId(w, 0, object);
                    ValueCodec.writeContextUnsigned(w, 1, property);
                    TagCodec.writeOpening(w, 3);
                    ValueCodec.encode(w, (BACnetValue) av1.get());
                    TagCodec.writeClosing(w, 3);
                    reply(from, new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(),
                            w.toByteArray()));
                }
                case ServiceChoice.WRITE_PROPERTY -> {
                    p.contextObjectId(0, "object");
                    p.contextEnumerated(1, "property");
                    av1.set(ApduParams.toValue(p.constructed(3, "value")));
                    reply(from, new Apdu.SimpleAck(c.invokeId(), c.serviceChoice()));
                }
                case ServiceChoice.SUBSCRIBE_COV -> {
                    subscribes.add(new long[] {p.contextUnsigned(0, "pid")});
                    subscribers.add(from);
                    reply(from, new Apdu.SimpleAck(c.invokeId(), c.serviceChoice()));
                }
                default -> reply(from, new Apdu.Reject(c.invokeId(), 9));
            }
        }

        private void reply(BACnetAddress to, Apdu apdu) throws Exception {
            link.send(Frames.unicast(to, false, apdu), to);
        }

        void notifyChange(BACnetAddress to, long pid, float value) throws Exception {
            byte[] params = CovCodec.encodeCovNotification(pid, ObjectIdentifier.of(ObjectType.DEVICE, 1001), AV1, 60,
                    List.of(PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                            new BACnetValue.Real(value))), 1476);
            reply(to, new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION, params));
        }

        @Override
        public void onFailure(int errorCode, String detail) {
            // not asserted
        }

        @Override
        public void onHubStatus(int status) {
            // not asserted
        }

        @Override
        public void onDropped(String why) {
            // not asserted
        }
    }

    // ---- tests --------------------------------------------------------------------------------------------------

    @Test
    @Requirement({"REQ-SC-003", "REQ-SC-021"})
    void aClientOnBacnetScDiscoversAndReadsAndWritesADeviceThroughTheHub() throws Exception {
        TestScHub hub = track(new TestScHub(deviceTlsHub()));
        DeviceNode device = new DeviceNode(hub.port());
        BACnetClient c = client(settingsFor(hub.port(), "client").build());
        c.connect();
        assertThat(c.getState()).isEqualTo(ClientState.CONNECTED);

        List<DiscoveredDevice> found = await(c.discover(Duration.ofMillis(800)));
        assertThat(found).hasSize(1);
        DiscoveredDevice d = found.get(0);
        assertThat(d.device()).isEqualTo(DEVICE);
        assertThat(d.address().isSecureConnect()).isTrue();
        assertThat(d.address().vmac()).isEqualTo(device.link.vmac());
        assertThat(d.address().socketAddress()).isNull();

        assertThat(await(c.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isEqualTo(new BACnetValue.Real(21.5f));
        await(c.writeProperty(DEVICE, AV1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), new BACnetValue.Real(30f)));
        assertThat(await(c.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isEqualTo(new BACnetValue.Real(30f));
        assertThatThrownBy(() -> await(c.readProperty(DEVICE, AV1, PropertyIdentifier.DESCRIPTION)))
                .isInstanceOf(BACnetErrorException.class);
        assertThat(c.statistics().datagramsSent()).isGreaterThanOrEqualTo(5);
    }

    /** The initiating side is on in the client: a peer that refuses Address-Resolution is asked once and the hub serves. */
    @Test
    void aClientSetToInitiateDirectConnectionsStillWorksThroughTheHubWithAPeerThatRefuses() throws Exception {
        TestScHub hub = track(new TestScHub(deviceTlsHub()));
        new DeviceNode(hub.port());
        BACnetClient c = client(settingsFor(hub.port(), "client").directConnectInitiate(true).build());
        c.connect();
        await(c.discover(Duration.ofMillis(800)));
        for (int i = 0; i < 3; i++) {
            assertThat(await(c.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                    .isEqualTo(new BACnetValue.Real(21.5f));
        }
        assertThat(hub.forwarded(com.monindo.protocol.bacnet.transport.sc.ScMessage.ADDRESS_RESOLUTION))
                .as("asked once, then a negative entry").isEqualTo(1);
    }

    private static SSLContext deviceTlsHub() throws Exception {
        TestPki.Identity id = PKI.valid("hub");
        return ScTls.context(id.cert(), id.key(), List.of(PKI.ca()), null, null);
    }

    @Test
    @Requirement({"REQ-SC-021", "REQ-COV-005"})
    void covNotificationsArriveOverBacnetSc() throws Exception {
        TestScHub hub = track(new TestScHub(deviceTlsHub()));
        DeviceNode device = new DeviceNode(hub.port());
        BACnetClient c = client(settingsFor(hub.port(), "client").build());
        c.connect();
        LinkedBlockingQueue<CovNotification> got = new LinkedBlockingQueue<>();
        c.subscribeCov(DEVICE, AV1).subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(CovNotification item) {
                got.add(item);
            }

            @Override
            public void onError(Throwable t) {
                // not expected
            }

            @Override
            public void onComplete() {
                // not expected
            }
        });
        long[] sub = device.subscribes.poll(10, TimeUnit.SECONDS);
        assertThat(sub).isNotNull();
        BACnetAddress who = device.subscribers.poll(1, TimeUnit.SECONDS);
        Thread.sleep(100);
        device.notifyChange(who, sub[0], 22f);
        CovNotification n = got.poll(5, TimeUnit.SECONDS);
        assertThat(n).isNotNull();
        assertThat(n.values().get(0).value()).isEqualTo(new BACnetValue.Real(22f));
    }

    @Test
    @Requirement({"REQ-SC-017", "REQ-SC-021"})
    void requestsFailAtOnceWhileTheHubIsDownAndWorkAgainWhenItReturns() throws Exception {
        TestScHub hub = new TestScHub(deviceTlsHub());
        int port = hub.port();
        DeviceNode device = new DeviceNode(port);
        SecureConnect settings = settingsFor(port, "client").minimumReconnect(Duration.ofSeconds(2))
                .maximumReconnect(Duration.ofSeconds(4)).build();
        BACnetClient c = client(settings);
        c.connect();
        assertThat(await(c.discover(Duration.ofMillis(600)))).hasSize(1);
        hub.close();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!hub.connected().isEmpty() && System.nanoTime() < end) {
            Thread.sleep(50);
        }
        Thread.sleep(300);
        assertThatThrownBy(() -> await(c.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOfAny(BACnetTransportException.class, com.monindo.protocol.bacnet.BACnetTimeoutException.class);
        assertThat(c.getState()).as("still connected: the link reconnects in the background")
                .isEqualTo(ClientState.CONNECTED);
        TestScHub back = track(new TestScHub(deviceTlsHub(), port));
        end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (back.connected().size() < 2 && System.nanoTime() < end) {
            Thread.sleep(100);
        }
        assertThat(back.connected()).hasSize(2);
        assertThat(await(c.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isEqualTo(new BACnetValue.Real(21.5f));
        assertThat(device.link.hubStatus()).isEqualTo(1);
    }

    @Test
    @Requirement({"REQ-SC-034", "REQ-SC-018"})
    void connectFailsClosedWithoutUsableCredentialsOrWithoutAHub(@org.junit.jupiter.api.io.TempDir Path tmp)
            throws Exception {
        // credentials that do not exist
        SecureConnect missing = SecureConnect.builder(URI.create("wss://127.0.0.1:1"), UUID.randomUUID())
                .credentials(tmp.resolve("no.pem"), tmp.resolve("no.key"), List.of(PKI.ca())).build();
        BACnetClient c1 = BACnetClient.builder().secureConnect(missing).build();
        assertThatThrownBy(c1::connect).isInstanceOf(BACnetTransportException.class);
        c1.close();
        // an expired certificate is not usable as our own
        TestPki.Identity expired = PKI.expired();
        SecureConnect old = SecureConnect.builder(URI.create("wss://127.0.0.1:1"), UUID.randomUUID())
                .credentials(expired.cert(), expired.key(), List.of(PKI.ca())).build();
        BACnetClient c2 = BACnetClient.builder().secureConnect(old).build();
        assertThatThrownBy(c2::connect).isInstanceOf(BACnetTransportException.class);
        c2.close();
        // valid credentials, nothing listening
        int free;
        try (var s = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            free = s.getLocalPort();
        }
        BACnetClient c3 = BACnetClient.builder().secureConnect(settingsFor(free, "client").build()).build();
        assertThatThrownBy(c3::connect).isInstanceOf(BACnetTransportException.class)
                .hasMessageContaining("no BACnet/SC hub connection");
        c3.close();
    }

    @Test
    @Requirement("REQ-SC-018")
    void secureConnectReplacesTheBacnetIpOptions() {
        SecureConnect s = settingsFor(1, "client").build();
        assertThatThrownBy(() -> BACnetClient.builder().secureConnect(s).bindAllInterfaces().build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetClient.builder().build()).isInstanceOf(IllegalStateException.class);
    }
}
