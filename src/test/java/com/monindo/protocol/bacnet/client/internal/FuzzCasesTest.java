package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.Frames;
import com.monindo.protocol.bacnet.BACnetAddress;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.StandardProtocolFamily;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Replays the 54 KB fuzz cases ({@code regression/fuzz-cases.json}) as datagrams to a connected client on 127.0.0.1.
 * Expectations from the KB, applied to a client: a malformed frame is never executed (no SimpleACK or ComplexACK);
 * a BVLC length mismatch is dropped without any reply; the client keeps working afterwards; the defensive
 * "unexpected exception" path of the receive loop is never taken.
 */
@Requirement({"REQ-SEC-002", "REQ-BVLL-005", "REQ-APDU-011", "SEC-IN-001", "SEC-IN-003"})
@Timeout(120)
class FuzzCasesTest {

    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

    @Test
    void clientSurvivesAndNeverExecutesMalformedFrames() throws Exception {
        List<Map<String, Object>> cases = Kb.array(Kb.object("regression/fuzz-cases.json"), "cases").stream()
                .map(MiniJson::object).toList();
        assertThat(cases).hasSize(54);
        List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
        try (DatagramChannel peer = DatagramChannel.open(StandardProtocolFamily.INET);
             BACnetClient client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                     .apduTimeout(Duration.ofMillis(500)).retries(0).diagnosticListener(events::add).build()) {
            peer.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            peer.configureBlocking(false);
            client.connect();
            InetSocketAddress target = ((DefaultBACnetClient) client).localAddress();
            List<String> violations = new ArrayList<>();
            for (Map<String, Object> c : cases) {
                byte[] frame = Hex.bytes((String) c.get("hex"));
                peer.send(ByteBuffer.wrap(frame), target);
                List<byte[]> replies = drain(peer, 80);
                boolean lengthMismatch = frame.length >= 4 && (frame[0] & 0xFF) == 0x81
                        && ((frame[2] & 0xFF) << 8 | (frame[3] & 0xFF)) != frame.length;
                if (lengthMismatch && !replies.isEmpty()) {
                    violations.add(c.get("mutation") + ": reply to a BVLC length mismatch");
                }
                for (byte[] reply : replies) {
                    String kind = kind(reply);
                    if (kind.equals("simple-ack") || kind.equals("complex-ack")) {
                        violations.add(c.get("mutation") + ": executed (" + kind + ")");
                    }
                }
                Thread.sleep(60); // stay under the reply rate limit, so replies are observed rather than suppressed
            }
            assertThat(violations).isEmpty();
            assertThat(events).noneMatch(e -> e.detail().startsWith("unexpected "));
            assertThat(client.isConnected()).isTrue();

            // Still working: a device on the peer socket answers a ReadProperty.
            peer.configureBlocking(true);
            BACnetAddress peerAddress = BACnetAddress.ip((InetSocketAddress) peer.getLocalAddress());
            client.registerDevice(DeviceIdentifier.of(5), peerAddress);
            var answer = client.readProperty(DeviceIdentifier.of(5), AV1, PropertyIdentifier.PRESENT_VALUE)
                    .toCompletableFuture();
            ByteBuffer buf = ByteBuffer.allocate(1600);
            InetSocketAddress from;
            Apdu.ConfirmedRequest req;
            do {
                buf.clear();
                from = (InetSocketAddress) peer.receive(buf);
                req = request(Arrays.copyOf(buf.array(), buf.position()));
            } while (req == null);
            ByteWriter w = new ByteWriter(64);
            ValueCodec.writeContextObjectId(w, 0, AV1);
            ValueCodec.writeContextUnsigned(w, 1, PropertyIdentifier.PRESENT_VALUE.value());
            TagCodec.writeOpening(w, 3);
            ValueCodec.encode(w, new BACnetValue.Real(1f));
            TagCodec.writeClosing(w, 3);
            peer.send(ByteBuffer.wrap(Frames.unicast(BACnetAddress.ip(from), false, new Apdu.ComplexAck(false,
                    false, req.invokeId(), 0, 0, ServiceChoice.READ_PROPERTY, w.toByteArray()))), from);
            assertThat(answer.get(5, TimeUnit.SECONDS)).isEqualTo(new BACnetValue.Real(1f));
        }
    }

    private static List<byte[]> drain(DatagramChannel ch, long millis) throws Exception {
        List<byte[]> out = new ArrayList<>();
        long end = System.nanoTime() + millis * 1_000_000;
        ByteBuffer buf = ByteBuffer.allocate(1600);
        while (System.nanoTime() < end) {
            buf.clear();
            if (ch.receive(buf) != null) {
                out.add(Arrays.copyOf(buf.array(), buf.position()));
            } else {
                Thread.sleep(2);
            }
        }
        return out;
    }

    private static String kind(byte[] datagram) {
        try {
            var bvlc = BvlcCodec.decode(datagram, datagram.length);
            if (!bvlc.carriesNpdu()) {
                return "bvlc-result";
            }
            ByteReader r = new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength());
            NpduCodec.decode(r);
            return switch (ApduCodec.decode(r)) {
                case Apdu.SimpleAck a -> "simple-ack";
                case Apdu.ComplexAck a -> "complex-ack";
                default -> "other";
            };
        } catch (Exception e) {
            return "undecodable";
        }
    }

    private static Apdu.ConfirmedRequest request(byte[] datagram) {
        try {
            var bvlc = BvlcCodec.decode(datagram, datagram.length);
            ByteReader r = new ByteReader(datagram, bvlc.npduOffset(), bvlc.npduLength());
            NpduCodec.decode(r);
            return ApduCodec.decode(r) instanceof Apdu.ConfirmedRequest c ? c : null;
        } catch (Exception e) {
            return null;
        }
    }
}
