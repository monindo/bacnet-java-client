package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.apdu.ApduParams;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ParamReader;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardProtocolFamily;
import java.nio.ByteBuffer;
import java.nio.channels.AsynchronousCloseException;
import java.nio.channels.DatagramChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A minimal BACnet/IP device on 127.0.0.1 for loopback tests. Answers Who-Is, ReadProperty, ReadPropertyMultiple,
 * WriteProperty, WritePropertyMultiple and SubscribeCOV(Property) from an in-memory property table. A test can
 * replace the confirmed-request handler to answer late, twice, with the wrong service, segmented, or not at all.
 *
 * <p>Test code only: it is not a BACnet server and does not follow the server-side requirements.
 */
final class FakeDevice implements AutoCloseable {

    /** A received datagram, decoded. */
    record Received(InetSocketAddress source, Apdu apdu, byte[] datagram) {
    }

    /** Custom handling of a confirmed request; return {@code true} if handled. */
    @FunctionalInterface
    interface Handler {
        boolean handle(FakeDevice device, InetSocketAddress from, Apdu.ConfirmedRequest request) throws Exception;
    }

    static final int VENDOR_ID = 999;
    private static final DecodeLimits LIMITS = DecodeLimits.DEFAULT;

    final int instance;
    final ObjectIdentifier deviceId;
    private final DatagramChannel channel;
    private final Thread thread;
    private final Map<String, BACnetValue> properties = new ConcurrentHashMap<>();
    private final Map<String, Integer> priorities = new ConcurrentHashMap<>();
    final BlockingQueue<Received> received = new LinkedBlockingQueue<>();
    final BlockingQueue<Received> confirmed = new LinkedBlockingQueue<>();
    final AtomicInteger subscriptions = new AtomicInteger();
    final List<long[]> subscribeRequests = new java.util.concurrent.CopyOnWriteArrayList<>();
    volatile Handler handler;
    /** Exceptions and assertion failures thrown by handlers; tests check it is empty. */
    final List<Throwable> handlerFailures = new java.util.concurrent.CopyOnWriteArrayList<>();
    volatile boolean answerWhoIs = true;
    volatile int maxApdu = 1476;
    volatile int segmentation = 3; // no-segmentation

    FakeDevice(int instance) throws IOException {
        this.instance = instance;
        this.deviceId = ObjectIdentifier.of(ObjectType.DEVICE, instance);
        this.channel = DatagramChannel.open(StandardProtocolFamily.INET);
        channel.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        this.thread = new Thread(this::loop, "fake-device-" + instance);
        thread.setDaemon(true);
        thread.start();
    }

    int port() {
        try {
            return ((InetSocketAddress) channel.getLocalAddress()).getPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    InetSocketAddress socketAddress() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), port());
    }

    BACnetAddress address() {
        return BACnetAddress.ip(socketAddress());
    }

    static String key(ObjectIdentifier object, long property, OptionalLong index) {
        return object.encoded() + ":" + property + (index.isPresent() ? "[" + index.getAsLong() + "]" : "");
    }

    void put(ObjectIdentifier object, long property, BACnetValue value) {
        properties.put(key(object, property, OptionalLong.empty()), value);
    }

    void put(ObjectIdentifier object, long property, long index, BACnetValue value) {
        properties.put(key(object, property, OptionalLong.of(index)), value);
    }

    BACnetValue get(ObjectIdentifier object, long property) {
        return properties.get(key(object, property, OptionalLong.empty()));
    }

    Integer priorityWritten(ObjectIdentifier object, long property) {
        return priorities.get(key(object, property, OptionalLong.empty()));
    }

    Received nextConfirmed(long timeoutMillis) throws InterruptedException {
        return confirmed.poll(timeoutMillis, TimeUnit.MILLISECONDS);
    }

    // ---- sending -------------------------------------------------------------------------------------------------

    void send(Apdu apdu, InetSocketAddress to) throws IOException {
        sendRaw(Frames.unicast(BACnetAddress.ip(to), false, apdu), to);
    }

    void sendRaw(byte[] datagram, InetSocketAddress to) throws IOException {
        channel.send(ByteBuffer.wrap(datagram), to);
    }

    void sendIAm(InetSocketAddress to) throws IOException {
        send(new Apdu.UnconfirmedRequest(ServiceChoice.I_AM,
                DiscoveryCodec.encodeIAm(deviceId, maxApdu, segmentation, VENDOR_ID)), to);
    }

    void complexAck(InetSocketAddress to, Apdu.ConfirmedRequest req, byte[] params) throws IOException {
        send(new Apdu.ComplexAck(false, false, req.invokeId(), 0, 0, req.serviceChoice(), params), to);
    }

    void simpleAck(InetSocketAddress to, Apdu.ConfirmedRequest req) throws IOException {
        send(new Apdu.SimpleAck(req.invokeId(), req.serviceChoice()), to);
    }

    void error(InetSocketAddress to, Apdu.ConfirmedRequest req, long errorClass, long errorCode) throws IOException {
        ByteWriter w = new ByteWriter(16);
        ValueCodec.writeUnsigned(w, 9, false, errorClass);
        ValueCodec.writeUnsigned(w, 9, false, errorCode);
        send(new Apdu.Error(req.invokeId(), req.serviceChoice(), w.toByteArray()), to);
    }

    // ---- receive loop --------------------------------------------------------------------------------------------

    private void loop() {
        ByteBuffer buffer = ByteBuffer.allocate(2048);
        while (channel.isOpen()) {
            try {
                buffer.clear();
                InetSocketAddress from = (InetSocketAddress) channel.receive(buffer);
                byte[] data = Arrays.copyOf(buffer.array(), buffer.position());
                onDatagram(from, data);
            } catch (AsynchronousCloseException e) {
                return;
            } catch (Exception e) {
                // Malformed input from the client under test is recorded by the test through `received`.
            }
        }
    }

    private void onDatagram(InetSocketAddress from, byte[] data) throws Exception {
        Bvlc bvlc = BvlcCodec.decode(data, data.length);
        if (!bvlc.carriesNpdu()) {
            received.add(new Received(from, null, data));
            return;
        }
        ByteReader r = new ByteReader(data, bvlc.npduOffset(), bvlc.npduLength());
        Npdu npdu = NpduCodec.decode(r);
        if (npdu.isNetworkMessage()) {
            return;
        }
        Apdu apdu = ApduCodec.decode(r);
        Received rec = new Received(from, apdu, data);
        received.add(rec);
        switch (apdu) {
            case Apdu.UnconfirmedRequest u when u.serviceChoice() == ServiceChoice.WHO_IS -> {
                DiscoveryCodec.WhoIs whoIs = DiscoveryCodec.decodeWhoIs(u.parameters(), LIMITS);
                if (answerWhoIs && (whoIs.low().isEmpty()
                        || (whoIs.low().getAsLong() <= instance && instance <= whoIs.high().getAsLong()))) {
                    sendIAm(from);
                }
            }
            case Apdu.ConfirmedRequest c -> {
                confirmed.add(rec);
                // Handlers run on their own thread: a handler that waits for a Segment-ACK must not block this loop.
                Thread.ofVirtual().start(() -> {
                    try {
                        Handler h = handler;
                        if (h == null || !h.handle(this, from, c)) {
                            standard(from, c);
                        }
                    } catch (Throwable t) {
                        // a reply racing with close() is a teardown artefact, not a handler failure
                        if (channel.isOpen()) {
                            handlerFailures.add(t);
                        }
                    }
                });
            }
            default -> {
                // acks from the client (SimpleACK to a confirmed notification, Segment-ACK, Abort) are recorded only
            }
        }
    }

    /** Serves the standard services from the property table. */
    void standard(InetSocketAddress from, Apdu.ConfirmedRequest c) throws IOException, DecodeException {
        switch (c.serviceChoice()) {
            case ServiceChoice.READ_PROPERTY -> readProperty(from, c);
            case ServiceChoice.READ_PROPERTY_MULTIPLE -> readPropertyMultiple(from, c);
            case ServiceChoice.WRITE_PROPERTY -> writeProperty(from, c);
            case ServiceChoice.WRITE_PROPERTY_MULTIPLE -> writePropertyMultiple(from, c);
            case ServiceChoice.SUBSCRIBE_COV, ServiceChoice.SUBSCRIBE_COV_PROPERTY -> {
                ParamReader p = new ParamReader(c.parameters(), LIMITS);
                long pid = p.contextUnsigned(0, "pid");
                p.contextObjectId(1, "object");
                OptionalLong confirmedFlag = p.nextIsContext(2) ? OptionalLong.of(p.contextBoolean(2, "c") ? 1 : 0)
                        : OptionalLong.empty();
                OptionalLong lifetime = p.nextIsContext(3) ? OptionalLong.of(p.contextUnsigned(3, "lifetime"))
                        : OptionalLong.empty();
                subscribeRequests.add(new long[] {pid, confirmedFlag.orElse(-1), lifetime.orElse(-1)});
                if (lifetime.isPresent()) {
                    subscriptions.incrementAndGet();
                } else {
                    subscriptions.decrementAndGet();
                }
                simpleAck(from, c);
            }
            default -> send(new Apdu.Reject(c.invokeId(), 9), from);
        }
    }

    private void readProperty(InetSocketAddress from, Apdu.ConfirmedRequest c) throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ObjectIdentifier object = p.contextObjectId(0, "object");
        long property = p.contextEnumerated(1, "property");
        OptionalLong index = p.optionalContextUnsigned(2, "index");
        p.expectEnd();
        BACnetValue v = properties.get(key(object, property, index));
        if (v == null) {
            error(from, c, 2, 32); // property, unknown-property
            return;
        }
        ByteWriter w = new ByteWriter(1476);
        ValueCodec.writeContextObjectId(w, 0, object);
        ValueCodec.writeContextUnsigned(w, 1, property);
        if (index.isPresent()) {
            ValueCodec.writeContextUnsigned(w, 2, index.getAsLong());
        }
        TagCodec.writeOpening(w, 3);
        ValueCodec.encode(w, v);
        TagCodec.writeClosing(w, 3);
        complexAck(from, c, w.toByteArray());
    }

    private void readPropertyMultiple(InetSocketAddress from, Apdu.ConfirmedRequest c)
            throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ByteWriter w = new ByteWriter(1476);
        while (!p.atEnd()) {
            ObjectIdentifier object = p.contextObjectId(0, "object");
            ValueCodec.writeContextObjectId(w, 0, object);
            p.opening(1, "list");
            TagCodec.writeOpening(w, 1);
            while (!p.nextIsClosing(1)) {
                long property = p.contextEnumerated(0, "property");
                OptionalLong index = p.optionalContextUnsigned(1, "index");
                ValueCodec.writeContextUnsigned(w, 2, property);
                if (index.isPresent()) {
                    ValueCodec.writeContextUnsigned(w, 3, index.getAsLong());
                }
                BACnetValue v = properties.get(key(object, property, index));
                if (v != null) {
                    TagCodec.writeOpening(w, 4);
                    ValueCodec.encode(w, v);
                    TagCodec.writeClosing(w, 4);
                } else {
                    TagCodec.writeOpening(w, 5);
                    ValueCodec.writeUnsigned(w, 9, false, 2);
                    ValueCodec.writeUnsigned(w, 9, false, 32);
                    TagCodec.writeClosing(w, 5);
                }
            }
            p.closing(1, "list");
            TagCodec.writeClosing(w, 1);
        }
        complexAck(from, c, w.toByteArray());
    }

    private void writeProperty(InetSocketAddress from, Apdu.ConfirmedRequest c) throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        ObjectIdentifier object = p.contextObjectId(0, "object");
        long property = p.contextEnumerated(1, "property");
        OptionalLong index = p.optionalContextUnsigned(2, "index");
        BACnetValue value = ApduParams.toValue(p.constructed(3, "value"));
        OptionalLong priority = p.optionalContextUnsigned(4, "priority");
        p.expectEnd();
        String k = key(object, property, index);
        if (!properties.containsKey(k)) {
            error(from, c, 2, 32);
            return;
        }
        properties.put(k, value);
        priorities.put(k, priority.isPresent() ? (int) priority.getAsLong() : 0);
        simpleAck(from, c);
    }

    private void writePropertyMultiple(InetSocketAddress from, Apdu.ConfirmedRequest c)
            throws IOException, DecodeException {
        ParamReader p = new ParamReader(c.parameters(), LIMITS);
        List<Runnable> writes = new ArrayList<>();
        while (!p.atEnd()) {
            ObjectIdentifier object = p.contextObjectId(0, "object");
            p.opening(1, "list");
            while (!p.nextIsClosing(1)) {
                long property = p.contextEnumerated(0, "property");
                OptionalLong index = p.optionalContextUnsigned(1, "index");
                BACnetValue value = ApduParams.toValue(p.constructed(2, "value"));
                OptionalLong priority = p.optionalContextUnsigned(3, "priority");
                String k = key(object, property, index);
                if (!properties.containsKey(k)) {
                    // WritePropertyMultiple-Error: [0] error, [1] first failed write
                    ByteWriter w = new ByteWriter(64);
                    TagCodec.writeOpening(w, 0);
                    ValueCodec.writeUnsigned(w, 9, false, 2);
                    ValueCodec.writeUnsigned(w, 9, false, 32);
                    TagCodec.writeClosing(w, 0);
                    TagCodec.writeOpening(w, 1);
                    ValueCodec.writeContextObjectId(w, 0, object);
                    ValueCodec.writeContextUnsigned(w, 1, property);
                    TagCodec.writeClosing(w, 1);
                    send(new Apdu.Error(c.invokeId(), c.serviceChoice(), w.toByteArray()), from);
                    return;
                }
                writes.add(() -> {
                    properties.put(k, value);
                    priorities.put(k, priority.isPresent() ? (int) priority.getAsLong() : 0);
                });
            }
            p.closing(1, "list");
        }
        writes.forEach(Runnable::run);
        simpleAck(from, c);
    }

    @Override
    public void close() throws IOException {
        channel.close();
        try {
            thread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
