package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import com.monindo.protocol.bacnet.apdu.FileCodec;
import com.monindo.protocol.bacnet.apdu.ObjectManagementCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.AlarmSummary;
import com.monindo.protocol.bacnet.BACnetError;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.EnrollmentSummary;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventInformation;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventSummary;
import com.monindo.protocol.bacnet.EventTransitions;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.FileRecordResult;
import com.monindo.protocol.bacnet.FileStreamResult;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * ReadRange, file access, CreateObject / DeleteObject and the alarm and event services, sent by a real client to
 * {@link FakeDevice} over UDP on 127.0.0.1: the parameters on the wire (KB packet-corpus vectors where there is one)
 * and how each kind of answer maps to the stage.
 */
@Timeout(30)
class ClientExtendedServicesTest {

    private static final int INSTANCE = 1003;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(INSTANCE);
    private static final ObjectIdentifier AV2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
    private static final ObjectIdentifier TL0 = ObjectIdentifier.of(ObjectType.TREND_LOG, 0);
    private static final ObjectIdentifier FILE1 = ObjectIdentifier.of(ObjectType.FILE, 1);
    private static final BACnetValue.Date DATE = new BACnetValue.Date(2026, 12, 5, 6);
    private static final BACnetValue.Time TIME = new BACnetValue.Time(10, 20, 30, 40);
    /** packet-corpus/OM-003 (bacnet-stack): ReadRange-ACK of two log records. */
    private static final String READ_RANGE_ACK = "0c0500000019833a058049025e0ea46d010104b4000000000f1e2c000000001f2a0400"
            + "0ea46d010104b4000f00000f1e2c3f8000001f2a04005f";

    /** How the device answers the next request. */
    interface Answer {
        void answer(FakeDevice d, InetSocketAddress from, Apdu.ConfirmedRequest req) throws Exception;
    }

    private FakeDevice device;
    private BACnetClient client;
    private volatile Answer answer;
    private final BlockingQueue<Apdu.ConfirmedRequest> requests = new LinkedBlockingQueue<>();

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(INSTANCE);
        client = BACnetClient.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(300))
                .retries(1)
                .resolveTimeout(Duration.ofMillis(500))
                .build();
        client.connect();
        client.registerDevice(DEVICE, device.address(), 1476);
        device.handler = (d, from, req) -> {
            requests.add(req);
            Answer a = answer;
            if (a == null) {
                return false;
            }
            a.answer(d, from, req);
            return true;
        };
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

    private Apdu.ConfirmedRequest lastRequest(int service) throws InterruptedException {
        Apdu.ConfirmedRequest r = requests.poll(5, TimeUnit.SECONDS);
        assertThat(r).isNotNull();
        assertThat(r.serviceChoice()).isEqualTo(service);
        return r;
    }

    private void ackWith(byte[] params) {
        answer = (d, from, req) -> d.complexAck(from, req, params);
    }

    // ---- ReadRange ----------------------------------------------------------------------------------------------

    @Test
    @Requirement({"REQ-RR-001", "REQ-RR-002"})
    void readRangeByPosition() throws Exception {
        ackWith(Hex.bytes(READ_RANGE_ACK));
        ReadRangeResult r = await(client.readRange(DEVICE, TL0, PropertyReference.of(PropertyIdentifier.LOG_BUFFER),
                new RangeSpec.ByPosition(1, 2)));
        // packet-corpus/OM-003: the request bnlab sent.
        assertThat(Hex.hex(lastRequest(ServiceChoice.READ_RANGE).parameters()))
                .isEqualTo("0c0500000019833e210131023f");
        assertThat(r.itemCount()).isEqualTo(2);
        assertThat(r.firstItem()).isTrue();
        assertThat(r.itemData()).hasSize(6);
    }

    @Test
    void readRangeAckForAnotherPropertyIsAProtocolError() {
        ackWith(Hex.bytes(READ_RANGE_ACK));
        assertThatThrownBy(() -> await(client.readRange(DEVICE, TL0,
                PropertyReference.of(PropertyIdentifier.LOG_BUFFER, 1), RangeSpec.all())))
                .isInstanceOf(BACnetProtocolException.class).hasMessageContaining("echo");
    }

    // ---- file access --------------------------------------------------------------------------------------------

    @Test
    @Requirement({"REQ-FILE-001", "REQ-FILE-002"})
    void atomicReadFileStream() throws Exception {
        // packet-corpus/OM-004 (bacnet-stack): end of file, no data.
        ackWith(Hex.bytes("110e3100600f"));
        FileStreamResult r = await(client.atomicReadFile(DEVICE, FILE1, 0, 32));
        assertThat(Hex.hex(lastRequest(ServiceChoice.ATOMIC_READ_FILE).parameters()))
                .isEqualTo("c4028000010e310021200f");
        assertThat(r.endOfFile()).isTrue();
        assertThat(r.data().length()).isZero();
    }

    @Test
    @Requirement("REQ-FILE-007")
    void atomicReadFileRecords() throws Exception {
        FileRecordResult expected = new FileRecordResult(false, 4,
                List.of(new BACnetValue.OctetString(Hex.bytes("6162"))));
        ackWith(FileCodec.encodeAtomicReadFileRecordAck(expected, 64));
        assertThat(await(client.atomicReadFileRecords(DEVICE, FILE1, 4, 1))).isEqualTo(expected);
        assertThat(Hex.hex(lastRequest(ServiceChoice.ATOMIC_READ_FILE).parameters()))
                .isEqualTo("c4028000011e310421011f");
    }

    @Test
    void streamAnswerToARecordRequestIsAProtocolError() {
        ackWith(Hex.bytes("110e3100600f"));
        assertThatThrownBy(() -> await(client.atomicReadFileRecords(DEVICE, FILE1, 0, 1)))
                .isInstanceOf(BACnetProtocolException.class).hasMessageContaining("malformed");
    }

    @Test
    @Requirement("REQ-FILE-004")
    void atomicWriteFileStreamCopiesTheData() throws Exception {
        ackWith(FileCodec.encodeAtomicWriteFileAck(true, 0));
        byte[] data = Hex.bytes("626e6c6162");
        CompletionStage<Long> stage = client.atomicWriteFile(DEVICE, FILE1, 0, data);
        data[0] = 0;
        assertThat(await(stage)).isZero();
        assertThat(Hex.hex(lastRequest(ServiceChoice.ATOMIC_WRITE_FILE).parameters()))
                .isEqualTo("c4028000010e31006505626e6c61620f");
    }

    @Test
    @Requirement("REQ-FILE-008")
    void atomicWriteFileRecordsReturnsTheStartRecord() throws Exception {
        ackWith(FileCodec.encodeAtomicWriteFileAck(false, 9));
        assertThat(await(client.atomicWriteFileRecords(DEVICE, FILE1, -1, List.of(Hex.bytes("01"))))).isEqualTo(9);
        assertThat(Hex.hex(lastRequest(ServiceChoice.ATOMIC_WRITE_FILE).parameters()))
                .isEqualTo("c4028000011e31ff210161011f");
    }

    @Test
    void writeLargerThanTheDeviceApduIsRefusedBeforeSending() {
        assertThatThrownBy(() -> await(client.atomicWriteFile(DEVICE, FILE1, 0, new byte[1500])))
                .isInstanceOf(BACnetProtocolException.class).hasMessageContaining("does not fit");
        assertThat(requests).isEmpty();
    }

    @Test
    void fileArgumentsAreChecked() {
        assertThatThrownBy(() -> client.atomicReadFile(DEVICE, AV2, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.atomicReadFile(DEVICE, FILE1, -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.atomicReadFile(DEVICE, FILE1, 0, 0x1_0000_0000L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.atomicWriteFile(DEVICE, FILE1, -2, new byte[1]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.atomicWriteFileRecords(DEVICE, FILE1, 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- object management --------------------------------------------------------------------------------------

    @Test
    @Requirement("REQ-OM-001")
    void createObjectByType() throws Exception {
        // packet-corpus/OM-001 (bacnet-stack): the device returns analog-value 2.
        ackWith(Hex.bytes("c400800002"));
        ObjectIdentifier created = await(client.createObject(DEVICE, ObjectType.ANALOG_VALUE,
                List.of(PropertyValue.of(PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
                        BACnetValue.CharacterString.of("bnlab-av-new")))));
        assertThat(created).isEqualTo(AV2);
        assertThat(Hex.hex(lastRequest(ServiceChoice.CREATE_OBJECT).parameters()))
                .isEqualTo("0e09020f1e094d2e750d00626e6c61622d61762d6e65772f1f");
    }

    @Test
    void createObjectAckOfAnotherTypeOrIdentifierIsAProtocolError() {
        ackWith(Hex.bytes("c400800002"));
        assertThatThrownBy(() -> await(client.createObject(DEVICE, ObjectType.BINARY_VALUE, List.of())))
                .isInstanceOf(BACnetProtocolException.class);
        assertThatThrownBy(() -> await(client.createObject(DEVICE, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 3),
                List.of()))).isInstanceOf(BACnetProtocolException.class);
    }

    @Test
    void createObjectErrorGivesTheFirstFailedElement() {
        answer = (d, from, req) -> d.send(new Apdu.Error(req.invokeId(), req.serviceChoice(),
                ObjectManagementCodec.encodeCreateObjectError(
                        new BACnetError(ErrorClass.PROPERTY, ErrorCode.VALUE_OUT_OF_RANGE), 2)), from);
        assertThatThrownBy(() -> await(client.createObject(DEVICE, AV2, List.of(
                PropertyValue.of(PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
                        BACnetValue.CharacterString.of("x")),
                PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), new BACnetValue.Real(1e9f))))))
                .isInstanceOfSatisfying(BACnetErrorException.class, e -> {
                    assertThat(e.error().errorCode()).isEqualTo(ErrorCode.VALUE_OUT_OF_RANGE);
                    assertThat(e.firstFailedElement()).isEqualTo(OptionalLong.of(2));
                    assertThat(e.firstFailedWrite()).isEmpty();
                });
    }

    @Test
    @Requirement("REQ-OM-002")
    void deleteObject() throws Exception {
        answer = (d, from, req) -> d.simpleAck(from, req);
        assertThat(await(client.deleteObject(DEVICE, AV2))).isNull();
        assertThat(Hex.hex(lastRequest(ServiceChoice.DELETE_OBJECT).parameters())).isEqualTo("c400800002");
    }

    @Test
    @Requirement("REQ-OM-003")
    void deleteOfTheDeviceObjectIsRefused() {
        answer = (d, from, req) -> d.error(from, req, ErrorClass.OBJECT.value(),
                ErrorCode.OBJECT_DELETION_NOT_PERMITTED.value());
        assertThatThrownBy(() -> await(client.deleteObject(DEVICE, ObjectIdentifier.of(ObjectType.DEVICE, INSTANCE))))
                .isInstanceOfSatisfying(BACnetErrorException.class, e -> {
                    assertThat(e.error().errorClass()).isEqualTo(ErrorClass.OBJECT);
                    assertThat(e.error().errorCode()).isEqualTo(ErrorCode.OBJECT_DELETION_NOT_PERMITTED);
                    assertThat(e.firstFailedElement()).isEmpty();
                });
    }

    // ---- alarms and events --------------------------------------------------------------------------------------

    @Test
    @Requirement("REQ-AE-001")
    void getEventInformationPages() throws Exception {
        EventInformation page = new EventInformation(List.of(new EventSummary(AV2, EventState.HIGH_LIMIT,
                new EventTransitions(false, true, true),
                List.of(new TimeStamp.OfDateTime(DATE, TIME), new TimeStamp.OfSequenceNumber(0),
                        new TimeStamp.OfTime(TIME)),
                NotifyType.ALARM, EventTransitions.ALL, List.of(100L, 100L, 200L))), true);
        ackWith(AlarmEventCodec.encodeGetEventInformationAck(page, 1476));
        assertThat(await(client.getEventInformation(DEVICE))).isEqualTo(page);
        assertThat(lastRequest(ServiceChoice.GET_EVENT_INFORMATION).parameters()).isEmpty();
        // packet-corpus/OM-005: an empty list.
        ackWith(Hex.bytes("0e0f1900"));
        assertThat(await(client.getEventInformation(DEVICE, AV2)).summaries()).isEmpty();
        assertThat(Hex.hex(lastRequest(ServiceChoice.GET_EVENT_INFORMATION).parameters())).isEqualTo("0c00800002");
    }

    @Test
    @Requirement("REQ-AE-002")
    void getAlarmSummary() throws Exception {
        List<AlarmSummary> list = List.of(new AlarmSummary(AV2, EventState.OFFNORMAL, EventTransitions.NONE));
        ackWith(AlarmEventCodec.encodeGetAlarmSummaryAck(list, 64));
        assertThat(await(client.getAlarmSummary(DEVICE))).isEqualTo(list);
        assertThat(lastRequest(ServiceChoice.GET_ALARM_SUMMARY).parameters()).isEmpty();
    }

    @Test
    @Requirement("REQ-AE-003")
    void getEnrollmentSummary() throws Exception {
        List<EnrollmentSummary> list = List.of(
                new EnrollmentSummary(AV2, EventType.OUT_OF_RANGE, EventState.NORMAL, 100, OptionalLong.of(5)));
        ackWith(AlarmEventCodec.encodeGetEnrollmentSummaryAck(list, 64));
        EnrollmentFilter filter = EnrollmentFilter.all().withAcknowledgment(EnrollmentFilter.Acknowledgment.ACKED);
        assertThat(await(client.getEnrollmentSummary(DEVICE, filter))).isEqualTo(list);
        assertThat(Hex.hex(lastRequest(ServiceChoice.GET_ENROLLMENT_SUMMARY).parameters())).isEqualTo("0901");
    }

    @Test
    @Requirement("REQ-AE-004")
    void acknowledgeAlarm() throws Exception {
        answer = (d, from, req) -> d.simpleAck(from, req);
        TimeStamp ts = new TimeStamp.OfDateTime(DATE, TIME);
        assertThat(await(client.acknowledgeAlarm(DEVICE, 7, AV2, EventState.HIGH_LIMIT, ts, "op",
                new TimeStamp.OfTime(TIME)))).isNull();
        assertThat(lastRequest(ServiceChoice.ACKNOWLEDGE_ALARM).parameters()).isEqualTo(
                AlarmEventCodec.encodeAcknowledgeAlarm(7, AV2, EventState.HIGH_LIMIT, ts,
                        BACnetValue.CharacterString.of("op"), new TimeStamp.OfTime(TIME), 1476));
        assertThatThrownBy(() -> client.acknowledgeAlarm(DEVICE, -1, AV2, EventState.NORMAL, ts, "op", ts))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ---- answers of the wrong kind ------------------------------------------------------------------------------

    @Test
    void simpleAckWhereAComplexAckIsExpected() {
        answer = (d, from, req) -> d.simpleAck(from, req);
        assertThatThrownBy(() -> await(client.getAlarmSummary(DEVICE)))
                .isInstanceOf(BACnetProtocolException.class).hasMessageContaining("SimpleACK");
    }

    @Test
    void complexAckWhereASimpleAckIsExpected() {
        ackWith(Hex.bytes("c400800002"));
        assertThatThrownBy(() -> await(client.deleteObject(DEVICE, AV2)))
                .isInstanceOf(BACnetProtocolException.class);
    }

    @Test
    void malformedAckIsAProtocolError() {
        ackWith(Hex.bytes("0e0f19"));
        assertThatThrownBy(() -> await(client.getEventInformation(DEVICE)))
                .isInstanceOf(BACnetProtocolException.class).hasMessageContaining("malformed");
    }

    @Test
    void rejectIsReported() {
        answer = (d, from, req) -> d.send(new Apdu.Reject(req.invokeId(),
                (int) RejectReason.UNRECOGNIZED_SERVICE.value()), from);
        assertThatThrownBy(() -> await(client.readRange(DEVICE, TL0,
                PropertyReference.of(PropertyIdentifier.LOG_BUFFER), RangeSpec.all())))
                .isInstanceOf(BACnetRejectException.class);
    }
}
