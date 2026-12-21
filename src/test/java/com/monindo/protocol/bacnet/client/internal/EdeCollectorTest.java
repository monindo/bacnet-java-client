package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.Blocking;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.EdeCollector;
import com.monindo.protocol.bacnet.ede.EdeCodeText;
import com.monindo.protocol.bacnet.ede.EdeHeader;
import com.monindo.protocol.bacnet.ede.EdeLayout;
import com.monindo.protocol.bacnet.ede.EdePoint;
import com.monindo.protocol.bacnet.ede.EdeSet;
import com.monindo.protocol.bacnet.ede.EdeStateText;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** EDE sets from {@link FakeDevice}. */
@Timeout(30)
class EdeCollectorTest {

    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(1001);
    private static final ObjectIdentifier DEV = ObjectIdentifier.of(ObjectType.DEVICE, 1001);
    private static final ObjectIdentifier AI1 = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 1);
    private static final ObjectIdentifier AO1 = ObjectIdentifier.of(ObjectType.ANALOG_OUTPUT, 1);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final ObjectIdentifier BI1 = ObjectIdentifier.of(ObjectType.BINARY_INPUT, 1);
    private static final ObjectIdentifier BV2 = ObjectIdentifier.of(ObjectType.BINARY_VALUE, 2);
    private static final ObjectIdentifier BO3 = ObjectIdentifier.of(ObjectType.BINARY_OUTPUT, 3);
    private static final ObjectIdentifier MSI1 = ObjectIdentifier.of(ObjectType.MULTI_STATE_INPUT, 1);
    private static final ObjectIdentifier MSV2 = ObjectIdentifier.of(ObjectType.MULTI_STATE_VALUE, 2);
    private static final ObjectIdentifier MSO3 = ObjectIdentifier.of(ObjectType.MULTI_STATE_OUTPUT, 3);

    private FakeDevice device;
    private BACnetClient client;

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(1001);
        client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .apduTimeout(Duration.ofSeconds(5)).retries(0)
                .limits(ClientLimits.builder().breakerThreshold(0).build()).build();
        client.connect();
        client.registerDevice(DEVICE, device.address(), 1476);
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        assertThat(device.handlerFailures).isEmpty();
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        return Blocking.await(stage, Duration.ofSeconds(10));
    }

    private void objects(ObjectIdentifier... objects) {
        List<BACnetValue> values = new ArrayList<>();
        for (ObjectIdentifier o : objects) {
            values.add(new BACnetValue.ObjectId(o));
        }
        long list = PropertyIdentifier.OBJECT_LIST.value();
        device.put(device.deviceId, list, 0, new BACnetValue.Unsigned(values.size()));
        device.put(device.deviceId, list, new BACnetValue.ValueList(values));
    }

    private void put(ObjectIdentifier object, PropertyIdentifier property, BACnetValue value) {
        device.put(object, property.value(), value);
    }

    private void name(ObjectIdentifier object, String name) {
        put(object, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of(name));
    }

    private void commandable(ObjectIdentifier object) {
        device.put(object, PropertyIdentifier.PRIORITY_ARRAY.value(), 0, new BACnetValue.Unsigned(16));
    }

    private void texts(ObjectIdentifier object, String... texts) {
        if (texts.length == 2 && !object.type().name().startsWith("multi")) {
            put(object, PropertyIdentifier.INACTIVE_TEXT, BACnetValue.CharacterString.of(texts[0]));
            put(object, PropertyIdentifier.ACTIVE_TEXT, BACnetValue.CharacterString.of(texts[1]));
            return;
        }
        List<BACnetValue> values = new ArrayList<>();
        for (String text : texts) {
            values.add(BACnetValue.CharacterString.of(text));
        }
        put(object, PropertyIdentifier.STATE_TEXT, new BACnetValue.ValueList(values));
    }

    /** Protocol_Services_Supported with SubscribeCOV (bit 5) set or clear. */
    private void subscribeCov(boolean supported) {
        boolean[] bits = new boolean[41];
        bits[ServiceChoice.READ_PROPERTY] = true;
        bits[ServiceChoice.READ_PROPERTY_MULTIPLE] = true;
        bits[ServiceChoice.SUBSCRIBE_COV] = supported;
        put(DEV, PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED, new BACnetValue.BitString(bits));
    }

    private static EdePoint point(EdeSet set, ObjectIdentifier object) {
        return set.document().points().stream().filter(p -> p.object().equals(object)).findFirst().orElseThrow();
    }

    @Test
    @Requirement("REQ-EDE-021")
    void thePropertiesFillTheirColumnsAndMissingOnesStayEmpty() throws Exception {
        ObjectIdentifier av2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
        objects(AV1, av2);
        name(AV1, "Supply");
        put(AV1, PropertyIdentifier.DESCRIPTION, BACnetValue.CharacterString.of("In the duct"));
        put(AV1, PropertyIdentifier.UNITS, new BACnetValue.Enumerated(62));
        commandable(AV1);
        put(AV1, PropertyIdentifier.RELINQUISH_DEFAULT, new BACnetValue.Real(20.5f));
        put(AV1, PropertyIdentifier.MIN_PRES_VALUE, new BACnetValue.Real(0.1f));
        put(AV1, PropertyIdentifier.MAX_PRES_VALUE, new BACnetValue.DoubleValue(100));
        put(AV1, PropertyIdentifier.HIGH_LIMIT, new BACnetValue.Unsigned(30));
        put(AV1, PropertyIdentifier.LOW_LIMIT, new BACnetValue.Signed(-5));
        put(AV1, PropertyIdentifier.NOTIFICATION_CLASS, new BACnetValue.Unsigned(9));
        // Wrong types and values that no column holds; a Relinquish_Default without a Priority_Array.
        put(av2, PropertyIdentifier.OBJECT_NAME, new BACnetValue.Unsigned(1));
        put(av2, PropertyIdentifier.UNITS, new BACnetValue.Enumerated(70_000));
        put(av2, PropertyIdentifier.HIGH_LIMIT, new BACnetValue.Real(Float.POSITIVE_INFINITY));
        put(av2, PropertyIdentifier.NOTIFICATION_CLASS, new BACnetValue.Unsigned(5_000_000));
        put(av2, PropertyIdentifier.RELINQUISH_DEFAULT, new BACnetValue.Real(1));

        EdeSet set = await(EdeCollector.collect(client, DEVICE, 2));
        assertThat(set.document().points()).containsExactly(
                new EdePoint("Supply", 1001, "Supply", AV1, Optional.of("In the duct"), Optional.of(20.5),
                        Optional.of(0.1), Optional.of(100.0), Optional.of(true), Optional.empty(), Optional.of(30.0),
                        Optional.of(-5.0), OptionalInt.empty(), OptionalInt.of(62), Optional.empty(),
                        OptionalInt.of(9)),
                EdePoint.builder(1001, av2).build());
        assertThat(set.units()).containsExactly(new EdeCodeText(62, "degrees-celsius"));
        assertThat(set.objectTypes()).containsExactly(new EdeCodeText(2, "analog-value"));
        assertThat(set.stateTexts()).isEmpty();
        assertThat(set.warnings()).isEmpty();
        // No Device object in the list: no project name.
        assertThat(set.document().header()).isEqualTo(new EdeHeader("", "1",
                set.document().header().lastChanged(), ""));
    }

    @Test
    @Requirement("REQ-EDE-022")
    void objectsWithTheSameTextsAndKindShareOneStateTextRow() throws Exception {
        objects(BI1, BV2, BO3, MSI1, MSV2, MSO3);
        texts(BI1, "Off", "On");
        texts(BV2, "Off", "On");
        put(BO3, PropertyIdentifier.INACTIVE_TEXT, BACnetValue.CharacterString.of("Closed"));
        texts(MSI1, "Auto", "Manual", "Off");
        texts(MSV2, "Off", "On");
        texts(MSO3, "Auto", "Manual", "Off");
        put(BV2, PropertyIdentifier.RELINQUISH_DEFAULT, new BACnetValue.Enumerated(1));
        commandable(BV2);

        EdeSet set = await(EdeCollector.collect(client, DEVICE, 10));
        assertThat(set.stateTexts()).containsExactly(new EdeStateText(1, List.of("Off", "On")),
                new EdeStateText(2, List.of("Auto", "Manual", "Off")), new EdeStateText(3, List.of("Off", "On")));
        assertThat(set.document().points()).extracting(EdePoint::stateTextReference).containsExactly(
                OptionalInt.of(1), OptionalInt.of(1), OptionalInt.empty(), OptionalInt.of(2), OptionalInt.of(3),
                OptionalInt.of(2));
        assertThat(set.stateTexts(point(set, BV2))).contains(List.of("Off", "On"));
        assertThat(set.stateTexts(point(set, MSO3))).contains(List.of("Auto", "Manual", "Off"));
        assertThat(point(set, BV2).presentValueDefault()).contains(1.0);
    }

    @Test
    void stateTextsThatAreNotTextsGiveNoRow() throws Exception {
        objects(MSI1, MSV2);
        put(MSI1, PropertyIdentifier.STATE_TEXT, new BACnetValue.ValueList(List.of(BACnetValue.CharacterString.of(
                "A"), new BACnetValue.Unsigned(1))));
        put(MSV2, PropertyIdentifier.STATE_TEXT, new BACnetValue.ValueList(List.of()));
        EdeSet set = await(EdeCollector.collect(client, DEVICE, 10));
        assertThat(set.stateTexts()).isEmpty();
        assertThat(set.document().points()).allMatch(p -> p.stateTextReference().isEmpty());
    }

    @Test
    @Requirement({"REQ-EDE-020", "REQ-EDE-023", "REQ-EDE-024"})
    void settableAndCovFollowWhatTheDeviceShows() throws Exception {
        objects(DEV, AI1, AO1, AV1, BV2);
        name(DEV, "Plant controller");
        commandable(AO1);
        subscribeCov(false);

        EdeSet set = await(EdeCollector.collect(client, DEVICE, 10));
        assertThat(set.document().points()).extracting(EdePoint::object).containsExactly(DEV, AI1, AO1, AV1, BV2);
        assertThat(set.document().points()).extracting(EdePoint::settable).containsExactly(Optional.of(false),
                Optional.of(false), Optional.of(true), Optional.empty(), Optional.empty());
        assertThat(set.document().points()).extracting(EdePoint::supportsCov).containsOnly(Optional.of(false));
        assertThat(set.document().header()).isEqualTo(new EdeHeader("Plant controller", "1",
                LocalDate.now(ZoneOffset.UTC).toString(), "", EdeLayout.V2_3));
        assertThat(set.objectTypes()).extracting(EdeCodeText::text).containsExactly("analog-input", "analog-output",
                "analog-value", "binary-value", "device");

        subscribeCov(true);
        set = await(EdeCollector.collect(client, DEVICE, 10));
        assertThat(set.document().points()).extracting(EdePoint::supportsCov).containsExactly(Optional.of(false),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    @Test
    @Requirement("REQ-EDE-025")
    void aDeviceWithoutReadPropertyMultipleGivesTheSameSet() throws Exception {
        objects(DEV, AO1, BI1, MSV2);
        name(DEV, "Plant controller");
        name(AO1, "Valve");
        commandable(AO1);
        put(AO1, PropertyIdentifier.RELINQUISH_DEFAULT, new BACnetValue.Real(0));
        texts(BI1, "Off", "On");
        texts(MSV2, "Auto", "Manual");
        subscribeCov(true);
        EdeSet withRpm = await(EdeCollector.collect(client, DEVICE, 10));

        device.handler = (d, from, req) -> {
            if (req.serviceChoice() != ServiceChoice.READ_PROPERTY_MULTIPLE) {
                return false;
            }
            d.send(new Apdu.Reject(req.invokeId(), (int) RejectReason.UNRECOGNIZED_SERVICE.value()), from);
            return true;
        };
        EdeSet withoutRpm = await(EdeCollector.collect(client, DEVICE, 10));
        assertThat(withoutRpm).isEqualTo(withRpm);
        assertThat(withoutRpm.stateTexts()).hasSize(2);
        assertThat(point(withoutRpm, AO1).settable()).contains(true);
        assertThat(point(withoutRpm, AO1).presentValueDefault()).contains(0.0);
    }

    @Test
    @Requirement("REQ-EDE-020")
    void manyObjectsAreReadInBatches() throws Exception {
        ObjectIdentifier[] objects = new ObjectIdentifier[70];
        for (int i = 0; i < objects.length; i++) {
            objects[i] = i % 2 == 0 ? ObjectIdentifier.of(ObjectType.BINARY_VALUE, i)
                    : ObjectIdentifier.of(ObjectType.MULTI_STATE_VALUE, i);
            texts(objects[i], "A", "B");
        }
        objects(objects);
        EdeSet set = await(EdeCollector.collect(client, DEVICE, 100));
        assertThat(set.document().points()).extracting(EdePoint::object).containsExactly(objects);
        assertThat(set.stateTexts()).hasSize(2);
    }

    @Test
    @Requirement("SEC-DOS-007")
    void moreObjectsThanAllowedReadNothingMore() throws Exception {
        objects(AV1, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2));
        assertThatThrownBy(() -> await(EdeCollector.collect(client, DEVICE, 1)))
                .isInstanceOf(BACnetOverloadException.class);
        assertThat(device.confirmed).noneMatch(r -> ((Apdu.ConfirmedRequest) r.apdu()).serviceChoice()
                == ServiceChoice.READ_PROPERTY_MULTIPLE);
    }

    @Test
    void failuresFailTheCall() throws Exception {
        objects(ObjectIdentifier.fromEncoded(0x00BF_FFFF));
        assertThatThrownBy(() -> await(EdeCollector.collect(client, DEVICE, 10)))
                .isInstanceOf(BACnetProtocolException.class);
        objects(AV1);
        device.handler = (d, from, req) -> {
            if (req.serviceChoice() != ServiceChoice.READ_PROPERTY_MULTIPLE) {
                return false;
            }
            d.send(new Apdu.Reject(req.invokeId(), (int) RejectReason.OTHER.value()), from);
            return true;
        };
        assertThatThrownBy(() -> await(EdeCollector.collect(client, DEVICE, 10)))
                .isInstanceOf(BACnetRejectException.class);
        assertThatThrownBy(() -> EdeCollector.collect(client, DEVICE, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdeCollector.collect(client, DeviceIdentifier.of(4_194_303), 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cancellingCancelsTheRunningRead() throws Exception {
        objects(AV1);
        device.handler = (d, from, req) -> req.serviceChoice() == ServiceChoice.READ_PROPERTY_MULTIPLE;
        CompletableFuture<EdeSet> set = EdeCollector.collect(client, DEVICE, 10).toCompletableFuture();
        for (int i = 0; i < 500 && device.confirmed.size() < 3; i++) {
            Thread.sleep(10);
        }
        set.cancel(false);
        for (int i = 0; i < 500 && client.statistics().activeTransactions() != 0; i++) {
            Thread.sleep(10);
        }
        assertThat(client.statistics().activeTransactions()).isZero();
    }
}
