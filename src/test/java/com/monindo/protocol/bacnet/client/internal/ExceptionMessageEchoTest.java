package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.apdu.DeviceManagementCodec;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ErrorCodec;
import com.monindo.protocol.bacnet.apdu.FileCodec;
import com.monindo.protocol.bacnet.apdu.ObjectManagementCodec;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.apdu.RangeCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.apdu.ServiceCodec;
import com.monindo.protocol.bacnet.apdu.WriteGroupCodec;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.TagCodec;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Kb;
import com.monindo.protocol.bacnet.kb.MiniJson;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.transport.BipTables;
import com.monindo.protocol.bacnet.transport.Bvlc6Codec;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.Frames;
import com.monindo.protocol.bacnet.type.AuditLogQueryParameters;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuthTokenRequest;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.Datatypes;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.InetAddress;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * SEC-ERR-002 (a bacnet-common requirement): no exception message (causes included) and no diagnostic event detail echoes a run of peer octets: not as hex, not
 * as a list of decimal numbers, not as text.
 *
 * <p>The inputs are the 54 KB fuzz cases, seeded mutations of them, and frames that carry a marker text in character
 * strings. They run through every decoder and datatype of bacnet-common, and through a running client: as unsolicited
 * datagrams, and as the parameters of the answers (ComplexACK and Error) to its requests.
 *
 * <p>A run is {@value #RUN} octets (or characters). A single decoded number, such as a value out of range, is not a run.
 */
@Timeout(300)
class ExceptionMessageEchoTest {

    private static final int RUN = 4;
    private static final int MUTATIONS_PER_CASE = 4;
    private static final int MAX_PARAMETERS = 1400;
    private static final String MARKER = "Zq7#Xv9@Kj3!Wm5";
    private static final DecodeLimits LIMITS = DecodeLimits.DEFAULT;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(5);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final ObjectIdentifier FILE1 = ObjectIdentifier.of(ObjectType.FILE, 1);
    private static final PropertyReference PRESENT = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);

    @Test
    void theDetectorSeesEveryFormOfAnEcho() {
        byte[] input = {(byte) 0xde, (byte) 0xad, (byte) 0xbe, (byte) 0xef};
        EchoDetector detector = new EchoDetector();
        detector.add(input);
        detector.add(MARKER.getBytes(StandardCharsets.UTF_16BE));
        for (String echo : List.of("bad deadbeef", "bad DE:AD:BE:EF", "bad 0xde, 0xad, 0xbe, 0xef",
                "bad [-34, -83, -66, -17]", "bad 222 173 190 239", "bad '" + MARKER.substring(3, 7) + "'")) {
            assertThat(detector.echoes(echo)).as(echo).isTrue();
        }
        for (String clean : List.of("BVLC length 10 for a datagram of 17 octets", "value out of range 0..4294967295",
                "request rejected: invalid-tag")) {
            assertThat(detector.echoes(clean)).as(clean).isFalse();
        }
    }

    @Test
    void noDecoderMessageEchoesItsInput() throws Exception {
        List<Datatype<?>> types = datatypes();
        assertThat(types).hasSizeGreaterThan(150);
        List<String> echoes = new ArrayList<>();
        Set<String> messages = ConcurrentHashMap.newKeySet();
        // Slices shared between a frame and its mutations are decoded once.
        Set<String> decoded = new java.util.HashSet<>();
        for (byte[] frame : frames()) {
            for (byte[] input : slices(frame)) {
                if (!decoded.add(Hex.hex(input))) {
                    continue;
                }
                EchoDetector detector = new EchoDetector();
                detector.add(input);
                Set<String> found = new java.util.HashSet<>();
                decodeEverything(input, types, found);
                for (String message : found) {
                    if (detector.echoes(message)) {
                        echoes.add(message + "  <-  " + Hex.hex(input));
                    }
                }
                messages.addAll(found);
            }
        }
        assertThat(echoes.stream().limit(20).toList()).isEmpty();
        assertThat(messages).hasSizeGreaterThan(100);
    }

    @Test
    void noClientExceptionOrDiagnosticEchoesPeerOctets() throws Exception {
        EchoDetector detector = new EchoDetector();
        List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
        Set<String> messages = ConcurrentHashMap.newKeySet();
        ClientLimits limits = ClientLimits.builder().maxDiagnosticEventsPerSecond(1_000_000)
                .maxIAmPerSecond(1_000_000).maxEventNotificationsPerSecond(1_000_000).breakerThreshold(100).build();
        try (FakeDevice device = new FakeDevice(5);
             BACnetClient client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                     .apduTimeout(Duration.ofSeconds(1)).retries(0).limits(limits).diagnosticListener(events::add)
                     .build()) {
            client.connect();
            client.registerDevice(DEVICE, device.address());
            client.eventNotifications().subscribe(sink(messages));
            client.receivedMessages().subscribe(sink(messages));
            client.discoveredDevices().subscribe(sink(messages));

            // Unsolicited datagrams, paced so that the loopback socket does not overflow.
            var target = ((DefaultBACnetClient) client).localAddress();
            long sent = 0;
            for (byte[] frame : inbound()) {
                detector.add(frame);
                device.sendRaw(frame, target);
                if (++sent % 16 == 0) {
                    Thread.sleep(5);
                }
            }
            Thread.sleep(500);

            // Answers to requests: the parameters of each ComplexACK and Error PDU are hostile.
            byte[][] answer = new byte[1][];
            boolean[] asError = new boolean[1];
            device.handler = (d, from, c) -> {
                byte[] parameters = answer[0];
                synchronized (detector) {
                    detector.add(parameters);
                }
                d.send(asError[0] ? new Apdu.Error(c.invokeId(), c.serviceChoice(), parameters)
                        : new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), parameters), from);
                return true;
            };
            for (byte[] parameters : answers()) {
                answer[0] = parameters;
                for (boolean error : new boolean[] {false, true}) {
                    asError[0] = error;
                    for (CompletionStage<?> stage : requests(client)) {
                        try {
                            stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
                        } catch (ExecutionException e) {
                            collect(e.getCause(), messages);
                        }
                    }
                }
            }
            assertThat(device.handlerFailures).isEmpty();
            awaitQuiet(events);
            events.forEach(e -> messages.add(e.detail()));

            assertThat(messages.stream().filter(detector::echoes).limit(20).toList()).isEmpty();
            // Not vacuous: both paths were reached, and the marker text does arrive as a value.
            assertThat(messages).anyMatch(m -> m.startsWith("malformed answer: "))
                    .anyMatch(m -> m.startsWith("malformed Error PDU: "));
            assertThat(events).anyMatch(e -> e.kind() == DiagnosticEvent.Kind.MALFORMED_DATAGRAM);
            answer[0] = readPropertyAck(characterString(0, MARKER.getBytes(StandardCharsets.UTF_8)));
            asError[0] = false;
            assertThat(client.readProperty(DEVICE, AV1, PRESENT).toCompletableFuture().get(10, TimeUnit.SECONDS))
                    .isEqualTo(BACnetValue.CharacterString.of(MARKER));
        }
    }

    // ---- what the client is asked to do ------------------------------------------------------------------------

    private static List<CompletionStage<?>> requests(BACnetClient client) {
        return List.of(
                client.readProperty(DEVICE, AV1, PRESENT),
                client.readProperty(DEVICE, AV1, PRESENT, Datatypes.REAL),
                client.readPropertyMultiple(DEVICE, List.of(new ReadAccessSpecification(AV1, List.of(PRESENT)))),
                client.writeProperty(DEVICE, AV1, PRESENT, new BACnetValue.Real(1f)),
                client.readRange(DEVICE, AV1, PRESENT, RangeSpec.all()),
                client.atomicReadFile(DEVICE, FILE1, 0, 10),
                client.atomicReadFileRecords(DEVICE, FILE1, 0, 1),
                client.atomicWriteFile(DEVICE, FILE1, 0, new byte[] {1}),
                client.createObject(DEVICE, ObjectType.ANALOG_VALUE, List.of()),
                client.getEventInformation(DEVICE),
                client.getAlarmSummary(DEVICE),
                client.getEnrollmentSummary(DEVICE, EnrollmentFilter.all()),
                client.privateTransfer(DEVICE, new PrivateTransfer(999, 1, Optional.empty())),
                client.auditLogQuery(DEVICE, new AuditLogQueryRequest(ObjectIdentifier.of(ObjectType.AUDIT_LOG, 1),
                        new AuditLogQueryParameters.Unknown(new BACnetValue.Unsigned(1)), Optional.empty(), 10)),
                client.authRequest(DEVICE,
                        new AuthRequest.OfTokenRequest(new AuthTokenRequest(1, List.of(2L), Optional.empty()))));
    }

    // ---- inputs ------------------------------------------------------------------------------------------------

    private static List<byte[]> cases() {
        List<byte[]> cases = Kb.array(Kb.object("regression/fuzz-cases.json"), "cases").stream()
                .map(c -> Hex.bytes((String) MiniJson.object(c).get("hex"))).toList();
        assertThat(cases).hasSize(54);
        return cases;
    }

    /** The fuzz cases, their mutations, and the marker frames. */
    private static List<byte[]> frames() {
        Random random = new Random(20261214L);
        List<byte[]> out = new ArrayList<>(cases());
        for (byte[] frame : cases()) {
            for (int i = 0; i < MUTATIONS_PER_CASE; i++) {
                out.add(mutate(frame, random));
            }
        }
        for (byte[] value : markerValues()) {
            out.add(value);
            for (int i = 0; i < MUTATIONS_PER_CASE; i++) {
                out.add(mutate(value, random));
            }
        }
        return out;
    }

    private static byte[] mutate(byte[] input, Random random) {
        byte[] out = input.clone();
        switch (random.nextInt(4)) {
            case 0 -> out = Arrays.copyOf(out, random.nextInt(out.length) + 1);
            case 1 -> {
                byte[] extra = new byte[1 + random.nextInt(16)];
                random.nextBytes(extra);
                out = Arrays.copyOf(out, out.length + extra.length);
                System.arraycopy(extra, 0, out, input.length, extra.length);
            }
            default -> {
                for (int i = random.nextInt(3); i >= 0; i--) {
                    int at = random.nextInt(out.length);
                    out[at] = (byte) (random.nextBoolean() ? out[at] ^ (1 << random.nextInt(8)) : random.nextInt(256));
                }
            }
        }
        // Half of the frames keep a correct BVLC length, so that they reach the deeper decoders.
        if (out.length >= 4 && (out[0] & 0xFF) == 0x81 && random.nextBoolean()) {
            out[2] = (byte) (out.length >> 8);
            out[3] = (byte) out.length;
        }
        return out;
    }

    /** The frame, and what follows its BVLC, NPDU and APDU headers in the usual layouts. */
    private static List<byte[]> slices(byte[] frame) {
        List<byte[]> out = new ArrayList<>(List.of(frame));
        for (int from : new int[] {6, 10}) {
            if (frame.length > from) {
                out.add(Arrays.copyOfRange(frame, from, frame.length));
            }
        }
        return out;
    }

    /** Character strings of the marker text in each character set, bare and inside constructed data. */
    private static List<byte[]> markerValues() {
        List<byte[]> strings = List.of(
                characterString(0, MARKER.getBytes(StandardCharsets.UTF_8)),
                characterString(4, MARKER.getBytes(StandardCharsets.UTF_16BE)),
                characterString(3, MARKER.getBytes(Charset.forName("UTF-32BE"))),
                characterString(5, MARKER.getBytes(StandardCharsets.ISO_8859_1)),
                characterString(99, MARKER.getBytes(StandardCharsets.UTF_8)));
        List<byte[]> out = new ArrayList<>();
        for (byte[] string : strings) {
            out.add(string);
            out.add(readPropertyAck(string));
            for (int tag = 0; tag < 6; tag++) {
                ByteWriter w = new ByteWriter(256);
                TagCodec.writeOpening(w, tag);
                w.bytes(string);
                TagCodec.writeClosing(w, tag);
                out.add(w.toByteArray());
                // The same octets under a context tag: a primitive where something else is expected.
                ByteWriter context = new ByteWriter(256);
                TagCodec.write(context, tag, true, MARKER.length());
                context.bytes(MARKER.getBytes(StandardCharsets.UTF_8));
                out.add(context.toByteArray());
            }
        }
        return out;
    }

    private static byte[] characterString(int charset, byte[] encoded) {
        ByteWriter w = new ByteWriter(128);
        TagCodec.write(w, 7, false, encoded.length + 1);
        w.u8(charset).bytes(encoded);
        return w.toByteArray();
    }

    private static byte[] readPropertyAck(byte[] value) {
        ByteWriter w = new ByteWriter(MAX_PARAMETERS + 32);
        ValueCodec.writeContextObjectId(w, 0, AV1);
        ValueCodec.writeContextUnsigned(w, 1, PropertyIdentifier.PRESENT_VALUE.value());
        TagCodec.writeOpening(w, 3);
        w.bytes(value);
        TagCodec.writeClosing(w, 3);
        return w.toByteArray();
    }

    /** The datagrams as they are, and their parameters as requests of every service. */
    private static List<byte[]> inbound() {
        List<byte[]> out = new ArrayList<>(frames());
        List<byte[]> parameters = new ArrayList<>(markerValues());
        cases().forEach(c -> parameters.add(parameters(c)));
        var peer = com.monindo.protocol.bacnet.BACnetAddress.ip(
                new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), 47808));
        for (byte[] p : parameters) {
            for (int service : new int[] {ServiceChoice.I_AM, ServiceChoice.I_HAVE,
                    ServiceChoice.UNCONFIRMED_COV_NOTIFICATION, ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION,
                    ServiceChoice.UNCONFIRMED_COV_NOTIFICATION_MULTIPLE, ServiceChoice.UNCONFIRMED_PRIVATE_TRANSFER,
                    ServiceChoice.UNCONFIRMED_TEXT_MESSAGE, ServiceChoice.WRITE_GROUP}) {
                out.add(Frames.unicast(peer, false, new Apdu.UnconfirmedRequest(service, p)));
            }
            for (int service : new int[] {ServiceChoice.CONFIRMED_COV_NOTIFICATION,
                    ServiceChoice.CONFIRMED_EVENT_NOTIFICATION, ServiceChoice.CONFIRMED_COV_NOTIFICATION_MULTIPLE,
                    ServiceChoice.CONFIRMED_PRIVATE_TRANSFER, ServiceChoice.CONFIRMED_TEXT_MESSAGE}) {
                out.add(Frames.unicast(peer, true, new Apdu.ConfirmedRequest(false, false, false, 0, 1476, 1, 0, 0,
                        service, p)));
            }
        }
        return out;
    }

    /** The answer parameters for the requests: fuzz parameters, one mutation of each, and the marker values. */
    private static List<byte[]> answers() {
        Random random = new Random(1214L);
        List<byte[]> out = new ArrayList<>(markerValues());
        for (byte[] frame : cases()) {
            byte[] p = parameters(frame);
            out.add(p);
            out.add(p.length == 0 ? p : mutate(p, random));
            out.add(readPropertyAck(p));
        }
        return out.stream().map(p -> p.length > MAX_PARAMETERS ? Arrays.copyOf(p, MAX_PARAMETERS) : p).toList();
    }

    /** The service parameters of a confirmed request frame; for a frame that does not decode, what follows 10 octets. */
    private static byte[] parameters(byte[] frame) {
        byte[] p;
        try {
            var bvlc = BvlcCodec.decode(frame, frame.length);
            ByteReader r = new ByteReader(frame, bvlc.npduOffset(), bvlc.npduLength());
            NpduCodec.decode(r);
            p = ApduCodec.decode(r) instanceof Apdu.ConfirmedRequest c ? c.parameters() : null;
        } catch (Exception e) {
            p = null;
        }
        if (p == null) {
            p = Arrays.copyOfRange(frame, Math.min(10, frame.length), frame.length);
        }
        return p.length > MAX_PARAMETERS ? Arrays.copyOf(p, MAX_PARAMETERS) : p;
    }

    // ---- decoders ----------------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Decoding {
        void run() throws Exception;
    }

    private static void decodeEverything(byte[] in, List<Datatype<?>> types, Set<String> messages) {
        List<Decoding> decodings = new ArrayList<>(List.of(
                () -> {
                    var bvlc = BvlcCodec.decode(in, in.length);
                    ByteReader r = new ByteReader(in, bvlc.npduOffset(), bvlc.npduLength());
                    NpduCodec.decode(r);
                    ApduCodec.decode(r);
                },
                () -> Bvlc6Codec.decode(in, in.length),
                () -> NpduCodec.decode(new ByteReader(in)),
                () -> ApduCodec.decode(new ByteReader(in)),
                () -> BipTables.decodeDistribution(in, 0, in.length),
                () -> BipTables.decodeForeignDevices(in, 0, in.length),
                () -> ValueCodec.decodeAll(new ByteReader(in), LIMITS),
                () -> AlarmEventCodec.decodeGetEventInformation(in, LIMITS),
                () -> AlarmEventCodec.decodeGetAlarmSummary(in, LIMITS),
                () -> AlarmEventCodec.decodeGetEventInformationAck(in, LIMITS),
                () -> AlarmEventCodec.decodeGetAlarmSummaryAck(in, LIMITS),
                () -> AlarmEventCodec.decodeGetEnrollmentSummary(in, LIMITS),
                () -> AlarmEventCodec.decodeGetEnrollmentSummaryAck(in, LIMITS),
                () -> AlarmEventCodec.decodeAcknowledgeAlarm(in, LIMITS),
                () -> AlarmEventCodec.decodeEventNotification(in, LIMITS),
                () -> ObjectManagementCodec.decodeCreateObject(in, LIMITS),
                () -> ObjectManagementCodec.decodeCreateObjectAck(in, LIMITS),
                () -> ObjectManagementCodec.decodeDeleteObject(in, LIMITS),
                () -> PropertyCodec.decodeReadPropertyAck(in, LIMITS),
                () -> PropertyCodec.decodeReadPropertyMultipleAck(in, LIMITS),
                () -> PropertyCodec.decodeReadProperty(in, LIMITS),
                () -> PropertyCodec.decodeReadPropertyMultiple(in, LIMITS),
                () -> PropertyCodec.decodeWriteProperty(in, LIMITS),
                () -> PropertyCodec.decodeWritePropertyMultiple(in, LIMITS),
                () -> WriteGroupCodec.decode(in, false, LIMITS),
                () -> WriteGroupCodec.decode(in, true, LIMITS),
                () -> DiscoveryCodec.decodeWhoIs(in, LIMITS),
                () -> DiscoveryCodec.decodeIAm(in, LIMITS),
                () -> DiscoveryCodec.decodeIHave(in, LIMITS),
                () -> DiscoveryCodec.decodeWhoHas(in, LIMITS),
                () -> RangeCodec.decodeReadRange(in, LIMITS),
                () -> RangeCodec.decodeReadRangeAck(in, LIMITS),
                () -> FileCodec.decodeAtomicReadFile(in, LIMITS),
                () -> FileCodec.decodeAtomicReadFileStreamAck(in, LIMITS),
                () -> FileCodec.decodeAtomicReadFileRecordAck(in, LIMITS),
                () -> FileCodec.decodeAtomicWriteFile(in, LIMITS),
                () -> FileCodec.decodeAtomicWriteFileAck(in, true, LIMITS),
                () -> FileCodec.decodeAtomicWriteFileAck(in, false, LIMITS),
                () -> CovCodec.decodeCovNotification(in, LIMITS),
                () -> CovCodec.decodeSubscribeCov(in, LIMITS),
                () -> CovCodec.decodeSubscribeCovProperty(in, LIMITS),
                () -> DeviceManagementCodec.decodeDeviceCommunicationControl(in, LIMITS),
                () -> DeviceManagementCodec.decodeReinitializeDevice(in, LIMITS),
                () -> DeviceManagementCodec.decodeTimeSynchronization(in, LIMITS)));
        for (int service = 0; service < 35; service++) {
            int choice = service;
            decodings.add(() -> ErrorCodec.decodeError(choice, in, LIMITS));
        }
        for (Datatype<?> type : types) {
            decodings.add(() -> ServiceCodec.decode(type, in, LIMITS));
        }
        // The typed ReadProperty path: a decoded value handed to a datatype.
        try {
            for (BACnetValue value : ValueCodec.decodeAll(new ByteReader(in), LIMITS).stream().limit(3).toList()) {
                for (Datatype<?> type : types) {
                    decodings.add(() -> type.decode(value));
                }
            }
        } catch (Exception e) {
            collect(e, messages);
        }
        for (Decoding decoding : decodings) {
            try {
                decoding.run();
            } catch (Exception e) {
                collect(e, messages);
            }
        }
    }

    /** Every public datatype constant of bacnet-common: each can be given to the typed ReadProperty. */
    private static List<Datatype<?>> datatypes() throws Exception {
        File location = new File(Datatype.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String directory = Datatype.class.getPackageName().replace('.', '/');
        List<String> entries;
        if (location.isDirectory()) {
            entries = Stream.of(new File(location, directory).list()).map(n -> directory + "/" + n).toList();
        } else {
            try (JarFile jar = new JarFile(location)) {
                entries = Collections.list(jar.entries()).stream().map(e -> e.getName())
                        .filter(n -> n.startsWith(directory + "/")).toList();
            }
        }
        List<Datatype<?>> types = new ArrayList<>();
        for (String entry : entries.stream().sorted().toList()) {
            if (!entry.endsWith(".class") || entry.contains("$")) {
                continue;
            }
            Class<?> type = Class.forName(entry.substring(0, entry.length() - 6).replace('/', '.'));
            if (!Modifier.isPublic(type.getModifiers())) {
                continue;
            }
            for (Field field : type.getFields()) {
                if (Modifier.isStatic(field.getModifiers()) && field.get(null) instanceof Datatype<?> datatype) {
                    types.add(datatype);
                }
            }
        }
        return types;
    }

    // ---- collecting --------------------------------------------------------------------------------------------

    private static void collect(Throwable t, Set<String> messages) {
        if (t == null) {
            return;
        }
        if (t.getMessage() != null) {
            messages.add(t.getMessage());
        }
        for (Throwable suppressed : t.getSuppressed()) {
            collect(suppressed, messages);
        }
        collect(t.getCause(), messages);
    }

    private static <T> Flow.Subscriber<T> sink(Set<String> messages) {
        return new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(T item) {
            }

            @Override
            public void onError(Throwable t) {
                collect(t, messages);
            }

            @Override
            public void onComplete() {
            }
        };
    }

    private static void awaitQuiet(List<DiagnosticEvent> events) throws InterruptedException {
        int size;
        do {
            size = events.size();
            Thread.sleep(200);
        } while (events.size() != size);
    }

    /** The runs of {@value #RUN} octets of the inputs, in the forms in which a message could echo them. */
    private static final class EchoDetector {

        private static final Pattern HEX = Pattern.compile("(?:(?:0x)?[0-9a-f]{2}[ :,\\-]{0,2}){" + RUN + ",}");
        private static final Pattern DECIMAL = Pattern.compile("-?\\d{1,3}(?:[ ,;]+-?\\d{1,3}){" + (RUN - 1) + ",}");

        private final Set<String> hex = ConcurrentHashMap.newKeySet();
        private final Set<String> text = ConcurrentHashMap.newKeySet();

        void add(byte[] input) {
            for (int i = 0; i + RUN <= input.length; i++) {
                hex.add(Hex.hex(Arrays.copyOfRange(input, i, i + RUN)));
                addText(input, i, StandardCharsets.ISO_8859_1, 1);
                addText(input, i, StandardCharsets.UTF_16BE, 2);
                addText(input, i, Charset.forName("UTF-32BE"), 4);
            }
        }

        private void addText(byte[] input, int from, Charset charset, int width) {
            if (from + RUN * width <= input.length) {
                String s = new String(input, from, RUN * width, charset);
                // Printable ASCII with at least three letters or digits: punctuation and padding prove nothing.
                if (s.chars().allMatch(c -> c >= 0x20 && c < 0x7F)
                        && s.chars().filter(Character::isLetterOrDigit).count() >= RUN - 1) {
                    text.add(s);
                }
            }
        }

        boolean echoes(String message) {
            for (int i = 0; i + RUN <= message.length(); i++) {
                if (text.contains(message.substring(i, i + RUN))) {
                    return true;
                }
            }
            Matcher m = HEX.matcher(message.toLowerCase(java.util.Locale.ROOT));
            while (m.find()) {
                String digits = m.group().replace("0x", "").replaceAll("[^0-9a-f]", "");
                for (int i = 0; i + 2 * RUN <= digits.length(); i++) {
                    if (hex.contains(digits.substring(i, i + 2 * RUN))) {
                        return true;
                    }
                }
            }
            Matcher d = DECIMAL.matcher(message);
            while (d.find()) {
                int[] numbers = Stream.of(d.group().split("[ ,;]+")).mapToInt(Integer::parseInt).toArray();
                for (int i = 0; i + RUN <= numbers.length; i++) {
                    byte[] octets = new byte[RUN];
                    for (int j = 0; j < RUN; j++) {
                        octets[j] = (byte) numbers[i + j];
                    }
                    if (hex.contains(Hex.hex(octets))) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
