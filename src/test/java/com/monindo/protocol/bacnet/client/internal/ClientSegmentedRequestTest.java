package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.apdu.FileCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Segmented requests over loopback: a fake device that announces it receives segmented requests reassembles them,
 * acknowledges each window, and answers. No lab server accepts segmented requests yet (KB {@code segmentation.md} §5,
 * SEG-010), so this is the only end-to-end evidence.
 */
@Timeout(30)
class ClientSegmentedRequestTest {

    private static final int INSTANCE = 4004;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(INSTANCE);
    private static final ObjectIdentifier FILE1 = ObjectIdentifier.of(ObjectType.FILE, 1);
    private static final int DEVICE_WINDOW = 3;

    private FakeDevice device;
    private BACnetClient client;

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(INSTANCE);
        device.maxApdu = 50;
        device.segmentation = 0; // segmented-both
        client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .apduTimeout(Duration.ofSeconds(2)).retries(1).resolveTimeout(Duration.ofSeconds(1))
                .limits(ClientLimits.defaults()).build();
        client.connect();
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

    /** Reassembles the segments of each invoke id, acknowledging segment 0 alone and then every full window. */
    private static final class Reassembler implements FakeDevice.Handler {
        private final Map<Integer, TreeMap<Integer, byte[]>> chunks = new HashMap<>();
        private final Map<Integer, Integer> acked = new HashMap<>();
        private final Map<Integer, Integer> last = new HashMap<>();
        final List<Apdu.ConfirmedRequest> whole = new java.util.concurrent.CopyOnWriteArrayList<>();
        volatile int segmentsReceived;

        @Override
        public boolean handle(FakeDevice d, InetSocketAddress from, Apdu.ConfirmedRequest c) throws Exception {
            if (!c.segmented()) {
                return false;
            }
            Apdu.ConfirmedRequest assembled = null;
            Apdu.SegmentAck ack = null;
            synchronized (this) {
                segmentsReceived++;
                int id = c.invokeId();
                TreeMap<Integer, byte[]> parts = chunks.computeIfAbsent(id, k -> new TreeMap<>());
                parts.put(c.sequenceNumber(), c.parameters());
                if (!c.moreFollows()) {
                    last.put(id, c.sequenceNumber());
                }
                int contiguous = -1;
                while (parts.containsKey(contiguous + 1)) {
                    contiguous++;
                }
                int ackedThrough = acked.getOrDefault(id, -1);
                boolean done = last.containsKey(id) && contiguous == last.get(id);
                if (contiguous > ackedThrough
                        && (ackedThrough < 0 || contiguous - ackedThrough >= DEVICE_WINDOW || done)) {
                    ack = new Apdu.SegmentAck(false, true, id, contiguous, DEVICE_WINDOW);
                    acked.put(id, contiguous);
                }
                if (done) {
                    ByteArrayOutputStream joined = new ByteArrayOutputStream();
                    parts.values().forEach(joined::writeBytes);
                    assembled = new Apdu.ConfirmedRequest(false, false, true, c.maxSegmentsCode(), c.maxApduCode(),
                            id, 0, 0, c.serviceChoice(), joined.toByteArray());
                    chunks.remove(id);
                    last.remove(id);
                }
            }
            if (ack != null) {
                d.send(ack, from);
            }
            if (assembled != null) {
                whole.add(assembled);
                answer(d, from, assembled);
            }
            return true;
        }

        private static void answer(FakeDevice d, InetSocketAddress from, Apdu.ConfirmedRequest c) throws Exception {
            if (c.serviceChoice() == ServiceChoice.ATOMIC_WRITE_FILE) {
                FileCodec.FileWriteRequest w = FileCodec.decodeAtomicWriteFile(c.parameters(),
                        DecodeLimits.DEFAULT);
                long start = ((FileCodec.FileWriteRequest.Stream) w).startPosition();
                d.complexAck(from, c, FileCodec.encodeAtomicWriteFileAck(true, start));
            } else {
                d.standard(from, c);
            }
        }
    }

    @Test
    @Requirement({"REQ-SEG-002", "REQ-SEG-003"})
    void largeWritePropertyMultipleIsSentInSegments() throws Exception {
        Reassembler reassembler = new Reassembler();
        device.handler = reassembler;
        List<WriteAccessSpecification> specs = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            ObjectIdentifier av = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, i);
            device.put(av, PropertyIdentifier.PRESENT_VALUE.value(), new BACnetValue.Real(0f));
            specs.add(new WriteAccessSpecification(av, List.of(PropertyValue.of(
                    PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), new BACnetValue.Real(i * 1.5f)))));
        }
        await(client.writePropertyMultiple(DEVICE, specs));

        for (int i = 1; i <= 20; i++) {
            assertThat(device.get(ObjectIdentifier.of(ObjectType.ANALOG_VALUE, i),
                    PropertyIdentifier.PRESENT_VALUE.value())).isEqualTo(new BACnetValue.Real(i * 1.5f));
        }
        assertThat(reassembler.whole).hasSize(1);
        assertThat(reassembler.segmentsReceived).isGreaterThan(DEVICE_WINDOW + 1);
        // Every segment fits the device's 50-octet APDU.
        for (FakeDevice.Received r : device.confirmed) {
            Apdu.ConfirmedRequest c = (Apdu.ConfirmedRequest) r.apdu();
            assertThat(c.segmented()).isTrue();
            assertThat(6 + c.parameters().length).isLessThanOrEqualTo(50);
        }
    }

    @Test
    @Requirement("REQ-SEG-002")
    void largeAtomicWriteFileIsSentInSegments() throws Exception {
        Reassembler reassembler = new Reassembler();
        device.handler = reassembler;
        byte[] data = new byte[1000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }
        assertThat(await(client.atomicWriteFile(DEVICE, FILE1, 0, data))).isZero();
        FileCodec.FileWriteRequest.Stream w = (FileCodec.FileWriteRequest.Stream)
                FileCodec.decodeAtomicWriteFile(reassembler.whole.get(0).parameters(), DecodeLimits.DEFAULT);
        assertThat(w.data().octets()).isEqualTo(data);
    }

    @Test
    void aDeviceThatDoesNotReceiveSegmentsKeepsTheOneApduLimit() throws Exception {
        for (int segmentation : new int[] {1, 3}) { // segmented-transmit, no-segmentation
            tearDown();
            setUp();
            device.segmentation = segmentation;
            assertThatThrownBy(() -> await(client.atomicWriteFile(DEVICE, FILE1, 0, new byte[200])))
                    .isInstanceOf(BACnetProtocolException.class)
                    .hasMessageContaining("maximum APDU");
            assertThat(device.confirmed).isEmpty();
        }
    }

    @Test
    void aRequestBeyondTheSegmentBoundIsRefused() {
        // 64 segments of 44 octets is the most a 50-octet device can take.
        assertThatThrownBy(() -> await(client.atomicWriteFile(DEVICE, FILE1, 0, new byte[64 * 44])))
                .isInstanceOf(BACnetProtocolException.class)
                .hasMessageContaining("segments");
        assertThat(device.confirmed).isEmpty();
    }

    @Test
    void aDeviceThatAbortsTheSegmentsFailsTheRequest() throws Exception {
        // As bacnet-server does: Abort segmentation-not-supported on the first segment.
        device.handler = (d, from, c) -> {
            d.send(new Apdu.Abort(true, c.invokeId(), (int) AbortReason.SEGMENTATION_NOT_SUPPORTED.value()), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.atomicWriteFile(DEVICE, FILE1, 0, new byte[200])))
                .isInstanceOfSatisfying(BACnetAbortException.class,
                        e -> assertThat(e.reason()).isEqualTo(AbortReason.SEGMENTATION_NOT_SUPPORTED));
        assertThat(device.confirmed).hasSize(1);
    }
}
