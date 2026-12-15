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
import com.monindo.protocol.bacnet.ede.EdePoint;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.time.Duration;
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

/** EDE data points from {@link FakeDevice}. */
@Timeout(30)
class EdeCollectorTest {

    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(1001);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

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

    private static EdePoint bare(String name, ObjectIdentifier object) {
        return new EdePoint(name, 1001, name, object, Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.of(false), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), OptionalInt.empty(), Optional.empty(), OptionalInt.empty());
    }

    @Test
    void thePropertiesFillTheirColumnsAndMissingOnesStayEmpty() throws Exception {
        ObjectIdentifier av2 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 2);
        objects(AV1, av2);
        put(AV1, PropertyIdentifier.OBJECT_NAME, BACnetValue.CharacterString.of("Supply"));
        put(AV1, PropertyIdentifier.DESCRIPTION, BACnetValue.CharacterString.of("In the duct"));
        put(AV1, PropertyIdentifier.UNITS, new BACnetValue.Enumerated(62));
        device.put(AV1, PropertyIdentifier.PRIORITY_ARRAY.value(), 0, new BACnetValue.Unsigned(16));
        put(AV1, PropertyIdentifier.MIN_PRES_VALUE, new BACnetValue.Real(0.1f));
        put(AV1, PropertyIdentifier.MAX_PRES_VALUE, new BACnetValue.DoubleValue(100));
        put(AV1, PropertyIdentifier.HIGH_LIMIT, new BACnetValue.Unsigned(30));
        put(AV1, PropertyIdentifier.LOW_LIMIT, new BACnetValue.Signed(-5));
        put(AV1, PropertyIdentifier.NOTIFICATION_CLASS, new BACnetValue.Unsigned(9));
        // Wrong types and values that no column holds.
        put(av2, PropertyIdentifier.OBJECT_NAME, new BACnetValue.Unsigned(1));
        put(av2, PropertyIdentifier.UNITS, new BACnetValue.Enumerated(70_000));
        put(av2, PropertyIdentifier.HIGH_LIMIT, new BACnetValue.Real(Float.POSITIVE_INFINITY));
        put(av2, PropertyIdentifier.NOTIFICATION_CLASS, new BACnetValue.Unsigned(5_000_000));

        assertThat(await(EdeCollector.collect(client, DEVICE, 2))).containsExactly(
                new EdePoint("Supply", 1001, "Supply", AV1, Optional.of("In the duct"), Optional.empty(),
                        Optional.of(0.1), Optional.of(100.0), Optional.of(true), Optional.empty(), Optional.of(30.0),
                        Optional.of(-5.0), Optional.empty(), OptionalInt.of(62), Optional.empty(), OptionalInt.of(9)),
                bare("", av2));
    }

    @Test
    void manyObjectsAreReadInBatches() throws Exception {
        ObjectIdentifier[] objects = new ObjectIdentifier[70];
        for (int i = 0; i < objects.length; i++) {
            objects[i] = ObjectIdentifier.of(ObjectType.BINARY_VALUE, i);
        }
        objects(objects);
        List<EdePoint> points = await(EdeCollector.collect(client, DEVICE, 100));
        assertThat(points).extracting(EdePoint::object).containsExactly(objects);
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
        CompletableFuture<List<EdePoint>> points = EdeCollector.collect(client, DEVICE, 10).toCompletableFuture();
        for (int i = 0; i < 500 && device.confirmed.size() < 3; i++) {
            Thread.sleep(10);
        }
        points.cancel(false);
        for (int i = 0; i < 500 && client.statistics().activeTransactions() != 0; i++) {
            Thread.sleep(10);
        }
        assertThat(client.statistics().activeTransactions()).isZero();
    }
}
