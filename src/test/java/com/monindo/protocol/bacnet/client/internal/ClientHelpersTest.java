package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.Blocking;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Blocking wait, Object_List discovery, batch read and value monitors against {@link FakeDevice}. */
@Timeout(30)
class ClientHelpersTest {

    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(1001);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    private static final long PV = PropertyIdentifier.PRESENT_VALUE.value();
    private static final long NAME = PropertyIdentifier.OBJECT_NAME.value();
    private static final long LIST = PropertyIdentifier.OBJECT_LIST.value();
    private static final PropertyReference PRESENT_VALUE = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);

    /** Delays of a second and more run a hundred times faster: poll intervals and COV lifetimes. */
    private static final class FastScheduler extends ScheduledThreadPoolExecutor {
        FastScheduler() {
            super(1);
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
            long millis = unit.toMillis(delay);
            return super.schedule(task, millis >= 1_000 ? millis / 100 : millis, TimeUnit.MILLISECONDS);
        }
    }

    private FakeDevice device;
    private BACnetClient client;
    private final FastScheduler scheduler = new FastScheduler();

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(1001);
        device.put(AV1, PV, new BACnetValue.Real(21.5f));
        device.put(AV1, NAME, BACnetValue.CharacterString.of("Zone 1"));
        connect(b -> { });
    }

    private void connect(Consumer<ClientLimits.Builder> limits) throws Exception {
        connect(limits, b -> { });
    }

    private void connect(Consumer<ClientLimits.Builder> limits, Consumer<BACnetClient.Builder> custom)
            throws Exception {
        if (client != null) {
            client.close();
        }
        ClientLimits.Builder l = ClientLimits.builder().breakerThreshold(0);
        limits.accept(l);
        BACnetClient.Builder b = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(300)).retries(0).resolveTimeout(Duration.ofMillis(300))
                .scheduler(scheduler).limits(l.build());
        custom.accept(b);
        client = b.build();
        client.connect();
        client.registerDevice(DEVICE, device.address(), 1476);
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        scheduler.shutdownNow();
        assertThat(device.handlerFailures).isEmpty();
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        return Blocking.await(stage, Duration.ofSeconds(10));
    }

    private static void eventually(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 500 && !condition.getAsBoolean(); i++) {
            Thread.sleep(10);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private long requests(int service) {
        return device.confirmed.stream()
                .filter(r -> ((Apdu.ConfirmedRequest) r.apdu()).serviceChoice() == service).count();
    }

    // ---- Blocking.await -----------------------------------------------------------------------------------------

    @Test
    void awaitReturnsTheValueAndThrowsTheFailureUnwrapped() throws Exception {
        assertThat(await(client.readProperty(DEVICE, AV1, PRESENT_VALUE))).isEqualTo(new BACnetValue.Real(21.5f));
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.UNITS)))
                .isInstanceOf(BACnetErrorException.class);
        assertThatThrownBy(() -> await(CompletableFuture.supplyAsync(() -> {
            throw new IllegalStateException("x");
        }))).isExactlyInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> await(CompletableFuture.failedFuture(new AssertionError("x"))))
                .isExactlyInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> Blocking.await(new CompletableFuture<>(), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void awaitTimeoutAndInterruptCancelTheTransaction() throws Exception {
        connect(l -> { }, b -> b.apduTimeout(Duration.ofSeconds(20)));
        device.handler = (d, from, req) -> true;
        CompletionStage<BACnetValue> read = client.readProperty(DEVICE, AV1, PRESENT_VALUE);
        assertThatThrownBy(() -> Blocking.await(read, Duration.ofMillis(50)))
                .isInstanceOf(BACnetTimeoutException.class);
        assertThat(read.toCompletableFuture()).isCancelled();
        eventually(() -> client.statistics().activeTransactions() == 0);

        CompletionStage<BACnetValue> second = client.readProperty(DEVICE, AV1, PRESENT_VALUE);
        Thread.currentThread().interrupt();
        assertThatThrownBy(() -> Blocking.await(second, Duration.ofDays(400_000)))
                .isInstanceOf(InterruptedException.class);
        assertThat(second.toCompletableFuture()).isCancelled();
        eventually(() -> client.statistics().activeTransactions() == 0);
    }

    // ---- Object_List ---------------------------------------------------------------------------------------------

    private List<ObjectIdentifier> objectList(int count) {
        List<ObjectIdentifier> objects = new ArrayList<>();
        List<BACnetValue> values = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ObjectIdentifier o = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, i);
            objects.add(o);
            values.add(new BACnetValue.ObjectId(o));
            device.put(device.deviceId, LIST, i, new BACnetValue.ObjectId(o));
        }
        device.put(device.deviceId, LIST, 0, new BACnetValue.Unsigned(count));
        device.put(device.deviceId, LIST, new BACnetValue.ValueList(values));
        return objects;
    }

    /** Aborts reads of the whole Object_List. */
    private FakeDevice.Handler noWholeList() {
        return (d, from, req) -> {
            byte[] p = req.parameters();
            // ReadProperty without array index: object (5 octets) and property (2 octets)
            if (req.serviceChoice() == ServiceChoice.READ_PROPERTY && p.length == 7 && p[6] == LIST) {
                d.send(new Apdu.Abort(true, req.invokeId(),
                        (int) AbortReason.SEGMENTATION_NOT_SUPPORTED.value()), from);
                return true;
            }
            return false;
        };
    }

    @Test
    void objectListInOneReadKeepsOrderAndRemovesDuplicates() throws Exception {
        List<ObjectIdentifier> objects = objectList(3);
        assertThat(await(client.readObjectList(DEVICE))).isEqualTo(objects);
        assertThat(requests(ServiceChoice.READ_PROPERTY)).isEqualTo(2);
        BACnetValue one = new BACnetValue.ObjectId(AV1);
        device.put(device.deviceId, LIST, new BACnetValue.ValueList(List.of(one, one)));
        assertThat(await(client.readObjectList(DEVICE))).containsExactly(AV1);
        device.put(device.deviceId, LIST, 0, new BACnetValue.Unsigned(0));
        assertThat(await(client.readObjectList(DEVICE))).isEmpty();
    }

    @Test
    void objectListInSegments() throws Exception {
        // The wait for the next segment is four segment timeouts: under the second that the scheduler makes shorter.
        connect(l -> { }, b -> b.segmentTimeout(Duration.ofMillis(200)));
        objectList(2);
        device.handler = (d, from, req) -> {
            if (req.parameters().length != 7) {
                return false;
            }
            ByteWriter w = new ByteWriter(64);
            ValueCodec.writeContextObjectId(w, 0, d.deviceId);
            ValueCodec.writeContextUnsigned(w, 1, LIST);
            com.monindo.protocol.bacnet.codec.TagCodec.writeOpening(w, 3);
            ValueCodec.encode(w, new BACnetValue.ObjectId(AV1));
            ValueCodec.encode(w, new BACnetValue.ObjectId(d.deviceId));
            com.monindo.protocol.bacnet.codec.TagCodec.writeClosing(w, 3);
            byte[] all = w.toByteArray();
            d.send(new Apdu.ComplexAck(true, true, req.invokeId(), 0, 2, req.serviceChoice(),
                    Arrays.copyOfRange(all, 0, 8)), from);
            Thread.sleep(50);
            d.send(new Apdu.ComplexAck(true, false, req.invokeId(), 1, 2, req.serviceChoice(),
                    Arrays.copyOfRange(all, 8, all.length)), from);
            return true;
        };
        assertThat(await(client.readObjectList(DEVICE))).containsExactly(AV1, device.deviceId);
    }

    @Test
    void objectListIsWalkedWhenTheDeviceCannotSendItWhole() throws Exception {
        List<ObjectIdentifier> objects = objectList(45);
        device.handler = noWholeList();
        assertThat(await(client.readObjectList(DEVICE))).isEqualTo(objects);
        assertThat(requests(ServiceChoice.READ_PROPERTY_MULTIPLE)).isEqualTo(3);
    }

    @Test
    @Requirement("SEC-DOS-007")
    void objectListLongerThanTheDecoderAcceptsIsWalked() throws Exception {
        connect(l -> l.maxDecodedValues(10).propertiesPerRequest(2));
        List<ObjectIdentifier> objects = objectList(12);
        assertThat(await(client.readObjectList(DEVICE))).isEqualTo(objects);
        assertThat(requests(ServiceChoice.READ_PROPERTY)).isEqualTo(1);
    }

    @Test
    @Requirement("SEC-DOS-007")
    void objectListBoundIsCheckedOnTheCountAndOnTheAnswer() throws Exception {
        connect(l -> l.maxObjectListSize(3));
        objectList(3);
        assertThat(await(client.readObjectList(DEVICE))).hasSize(3);
        device.put(device.deviceId, LIST, 0, new BACnetValue.Unsigned(4_000_000_000L));
        device.confirmed.clear();
        assertThatThrownBy(() -> await(client.readObjectList(DEVICE))).isInstanceOf(BACnetOverloadException.class);
        assertThat(requests(ServiceChoice.READ_PROPERTY)).isEqualTo(1);
        objectList(4);
        device.put(device.deviceId, LIST, 0, new BACnetValue.Unsigned(3)); // the device understates it
        assertThatThrownBy(() -> await(client.readObjectList(DEVICE))).isInstanceOf(BACnetOverloadException.class);
    }

    @Test
    void objectListRefusesWrongTypesAndVanishedElements() throws Exception {
        objectList(2);
        device.put(device.deviceId, LIST, 0, new BACnetValue.Real(2));
        assertThatThrownBy(() -> await(client.readObjectList(DEVICE))).isInstanceOf(BACnetProtocolException.class);
        device.put(device.deviceId, LIST, 0, new BACnetValue.Unsigned(2));
        device.put(device.deviceId, LIST, new BACnetValue.ValueList(
                List.of(new BACnetValue.ObjectId(AV1), new BACnetValue.Real(1))));
        assertThatThrownBy(() -> await(client.readObjectList(DEVICE))).isInstanceOf(BACnetProtocolException.class);
        device.put(device.deviceId, LIST, 0, new BACnetValue.Unsigned(3));
        device.handler = noWholeList();
        assertThatThrownBy(() -> await(client.readObjectList(DEVICE))).isInstanceOf(BACnetErrorException.class);
        device.handler = (d, from, req) -> {
            d.send(new Apdu.Reject(req.invokeId(), (int) RejectReason.OTHER.value()), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readObjectList(DEVICE))).isInstanceOf(BACnetRejectException.class);
    }

    @Test
    void cancellingAWalkCancelsItsRequests() throws Exception {
        connect(l -> l.propertiesPerRequest(1), b -> b.apduTimeout(Duration.ofSeconds(20)));
        objectList(10);
        FakeDevice.Handler whole = noWholeList();
        device.handler = (d, from, req) -> {
            byte[] p = req.parameters();
            if (req.serviceChoice() == ServiceChoice.READ_PROPERTY && p.length == 9 && p[8] != 0) {
                return true; // silent for every element
            }
            return whole.handle(d, from, req);
        };
        CompletableFuture<?> walk = client.readObjectList(DEVICE).toCompletableFuture();
        eventually(() -> requests(ServiceChoice.READ_PROPERTY) == 4);
        walk.cancel(false);
        eventually(() -> client.statistics().activeTransactions() == 0);
        Thread.sleep(100);
        assertThat(requests(ServiceChoice.READ_PROPERTY)).isEqualTo(4);
    }

    // ---- batch ---------------------------------------------------------------------------------------------------

    /** {@code n} objects with a Present_Value equal to their instance, and one specification for each. */
    private List<ReadAccessSpecification> values(int n) {
        List<ReadAccessSpecification> specs = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            ObjectIdentifier o = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, i);
            device.put(o, PV, new BACnetValue.Real(i));
            specs.add(ReadAccessSpecification.of(o, PropertyIdentifier.PRESENT_VALUE));
        }
        return specs;
    }

    private static void assertInOrder(List<PropertyResult> results, int n) {
        assertThat(results).hasSize(n);
        for (int i = 0; i < n; i++) {
            assertThat(results.get(i).object().instance()).isEqualTo(i + 1);
            assertThat(results.get(i).value()).contains(new BACnetValue.Real(i + 1));
        }
    }

    @Test
    @Requirement("SEC-DOS-007")
    void batchSendsAtMostPropertiesPerRequestInRequestOrder() throws Exception {
        connect(l -> l.propertiesPerRequest(3));
        assertInOrder(await(client.readBatch(DEVICE, values(8))), 8);
        assertThat(requests(ServiceChoice.READ_PROPERTY_MULTIPLE)).isEqualTo(3);
        assertThat(await(client.readBatch(DEVICE, List.of(ReadAccessSpecification.of(AV1,
                PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.UNITS, PropertyIdentifier.OBJECT_NAME)))))
                .extracting(PropertyResult::isSuccess).containsExactly(true, false, true);
    }

    @Test
    @Requirement("SEC-DOS-007")
    void batchHasAtMostMaxConcurrentChunksInFlight() throws Exception {
        // One in flight and one queued for the device: a third request at once would be refused.
        connect(l -> l.propertiesPerRequest(2).maxInFlightPerDevice(1).maxQueuedPerDevice(1)
                .maxConcurrentBatchChunks(2));
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        assertInOrder(await(client.readBatch(DEVICE, values(40))), 40);
        connect(l -> l.propertiesPerRequest(2).maxConcurrentBatchChunks(3));
        device.handler = (d, from, req) -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            Thread.sleep(20);
            running.decrementAndGet();
            return false;
        };
        assertInOrder(await(client.readBatch(DEVICE, values(20))), 20);
        assertThat(most).hasValue(3);
    }

    @Test
    void batchHalvesRequestsWhoseAnswerIsTooLarge() throws Exception {
        List<ReadAccessSpecification> specs = values(8);
        FakeDevice.Handler small = (d, from, req) -> {
            if (req.serviceChoice() == ServiceChoice.READ_PROPERTY_MULTIPLE && req.parameters().length > 2 * 9) {
                d.send(new Apdu.Abort(true, req.invokeId(), (int) AbortReason.BUFFER_OVERFLOW.value()), from);
                return true;
            }
            return false;
        };
        device.handler = small;
        assertInOrder(await(client.readBatch(DEVICE, specs)), 8);
        // A single property that is still too large fails the call.
        device.handler = (d, from, req) -> {
            d.send(new Apdu.Abort(true, req.invokeId(), (int) AbortReason.APDU_TOO_LONG.value()), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readBatch(DEVICE, specs))).isInstanceOf(BACnetAbortException.class);
    }

    @Test
    void batchHalvesRequestsThatDoNotFitTheDevice() throws Exception {
        client.registerDevice(DEVICE, device.address(), 50);
        assertInOrder(await(client.readBatch(DEVICE, values(20))), 20);
        assertThat(requests(ServiceChoice.READ_PROPERTY_MULTIPLE)).isGreaterThan(1);
    }

    @Test
    void batchUsesReadPropertyWithoutReadPropertyMultiple() throws Exception {
        connect(l -> l.propertiesPerRequest(4));
        device.handler = (d, from, req) -> {
            if (req.serviceChoice() == ServiceChoice.READ_PROPERTY_MULTIPLE) {
                d.send(new Apdu.Reject(req.invokeId(), (int) RejectReason.UNRECOGNIZED_SERVICE.value()), from);
                return true;
            }
            return false;
        };
        List<ReadAccessSpecification> specs = new ArrayList<>(values(12));
        specs.add(ReadAccessSpecification.of(AV1, PropertyIdentifier.UNITS));
        List<PropertyResult> results = await(client.readBatch(DEVICE, specs));
        assertInOrder(results.subList(0, 12), 12);
        assertThat(results.get(12).error()).isPresent();
        assertThat(requests(ServiceChoice.READ_PROPERTY_MULTIPLE)).isLessThanOrEqualTo(2);
        assertThat(requests(ServiceChoice.READ_PROPERTY)).isEqualTo(13);
    }

    @Test
    void batchReadsPropertyByPropertyAfterAnErrorForTheWholeRequest() throws Exception {
        device.handler = (d, from, req) -> {
            if (req.serviceChoice() == ServiceChoice.READ_PROPERTY_MULTIPLE) {
                d.error(from, req, 1, 31);
                return true;
            }
            return false;
        };
        assertInOrder(await(client.readBatch(DEVICE, values(3))), 3);
    }

    @Test
    void batchRefusesAnAnswerThatDoesNotEchoTheRequest() {
        List<ReadAccessSpecification> specs = values(3);
        device.handler = (d, from, req) -> {
            d.standard(from, new Apdu.ConfirmedRequest(false, false, true, 0, 5, req.invokeId(), 0, 0,
                    req.serviceChoice(), PropertyCodec.encodeReadPropertyMultiple(specs.subList(0, 2), 200)));
            return true;
        };
        assertThatThrownBy(() -> await(client.readBatch(DEVICE, specs.subList(1, 3))))
                .isInstanceOf(BACnetProtocolException.class);
    }

    @Test
    void batchFailsAsAWholeAndCancelsTheOtherRequests() throws Exception {
        connect(l -> l.propertiesPerRequest(1));
        device.handler = (d, from, req) -> true;
        assertThatThrownBy(() -> await(client.readBatch(DEVICE, values(6))))
                .isInstanceOf(BACnetTimeoutException.class);
        eventually(() -> client.statistics().activeTransactions() == 0);
        Thread.sleep(100);
        assertThat(requests(ServiceChoice.READ_PROPERTY)).isLessThanOrEqualTo(4);
        client.disconnect();
        assertThatThrownBy(() -> await(client.readBatch(DEVICE, values(6))))
                .isInstanceOf(BACnetClosedException.class);
    }

    @Test
    @Requirement("SEC-DOS-007")
    void batchRefusesTooManyPropertiesAndSpecialProperties() throws Exception {
        connect(l -> l.maxBatchReferences(3));
        assertThat(await(client.readBatch(DEVICE, values(3)))).hasSize(3);
        device.confirmed.clear();
        assertThatThrownBy(() -> await(client.readBatch(DEVICE, values(4))))
                .isInstanceOf(BACnetOverloadException.class);
        for (PropertyIdentifier special : List.of(PropertyIdentifier.ALL, PropertyIdentifier.REQUIRED,
                PropertyIdentifier.OPTIONAL)) {
            assertThatThrownBy(() -> client.readBatch(DEVICE, List.of(ReadAccessSpecification.of(AV1, special))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> client.readBatch(DEVICE, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(device.confirmed).isEmpty();
    }

    @Test
    @Requirement("SEC-DOS-007")
    void helperOperationsAtOnceAreBounded() throws Exception {
        connect(l -> l.maxConcurrentHelperOperations(2), b -> b.apduTimeout(Duration.ofSeconds(20)));
        device.handler = (d, from, req) -> true;
        CompletableFuture<?> list = client.readObjectList(DEVICE).toCompletableFuture();
        CompletableFuture<?> batch = client.readBatch(DEVICE, values(1)).toCompletableFuture();
        assertThatThrownBy(() -> await(client.readBatch(DEVICE, values(1))))
                .isInstanceOf(BACnetOverloadException.class);
        assertThatThrownBy(() -> await(client.readObjectList(DEVICE))).isInstanceOf(BACnetOverloadException.class);
        list.cancel(false);
        CompletableFuture<?> next = client.readObjectList(DEVICE).toCompletableFuture();
        assertThat(next).isNotDone();
        next.cancel(false);
        batch.cancel(false);
        device.handler = null;
        for (int i = 0; i < 5; i++) {
            assertThat(await(client.readBatch(DEVICE, values(1)))).hasSize(1); // completed calls free their slot
        }
    }

    @Test
    @Requirement("SEC-DOS-007")
    void helperLimitsHaveRanges() {
        assertThatThrownBy(() -> ClientLimits.builder().maxObjectListSize(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ClientLimits.builder().maxBatchReferences(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ClientLimits.builder().propertiesPerRequest(1_001))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ClientLimits.builder().maxConcurrentBatchChunks(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ClientLimits.builder().maxConcurrentHelperOperations(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ClientLimits.builder().maxMonitors(-1))
                .isInstanceOf(IllegalArgumentException.class);
        ClientLimits d = ClientLimits.defaults();
        assertThat(new int[] {d.maxObjectListSize(), d.maxBatchReferences(), d.propertiesPerRequest(),
                d.maxConcurrentBatchChunks(), d.maxConcurrentHelperOperations(), d.maxMonitors()})
                .containsExactly(10_000, 10_000, 20, 2, 64, 1_000);
    }

    // ---- monitor -------------------------------------------------------------------------------------------------

    private static final class Watch implements Flow.Subscriber<ValueUpdate> {
        final LinkedBlockingQueue<ValueUpdate> updates = new LinkedBlockingQueue<>();
        final CompletableFuture<Throwable> failed = new CompletableFuture<>();
        final CountDownLatch completed = new CountDownLatch(1);
        volatile Flow.Subscription subscription;
        private final long demand;

        Watch() {
            this(Long.MAX_VALUE);
        }

        Watch(long demand) {
            this.demand = demand;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            if (demand > 0) {
                s.request(demand);
            }
        }

        @Override
        public void onNext(ValueUpdate item) {
            updates.add(item);
        }

        @Override
        public void onError(Throwable t) {
            failed.complete(t);
        }

        @Override
        public void onComplete() {
            completed.countDown();
        }

        ValueUpdate next() throws InterruptedException {
            ValueUpdate update = updates.poll(5, TimeUnit.SECONDS);
            assertThat(update).isNotNull();
            return update;
        }

        float value() throws InterruptedException {
            return ((BACnetValue.Real) next().value().orElseThrow()).value();
        }
    }

    private Watch watch(MonitorOptions options) {
        Watch watch = new Watch();
        client.monitor(DEVICE, AV1, PRESENT_VALUE, options).subscribe(watch);
        return watch;
    }

    private void notify(long processId, float value) throws Exception {
        InetSocketAddress to = ((DefaultBACnetClient) client).localAddress();
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION,
                CovCodec.encodeCovNotification(processId, device.deviceId, AV1, 60,
                        List.of(PropertyValue.of(PRESENT_VALUE, new BACnetValue.Real(value))), 1476)), to);
    }

    /** A slow safety poll, so that only the test decides what arrives. */
    private static MonitorOptions longLifetime() {
        return MonitorOptions.defaults().cov(CovOptions.defaults().lifetime(Duration.ofDays(1)));
    }

    @Test
    void monitorUsesCovAndPublishesChangesOnly() throws Exception {
        Watch watch = watch(longLifetime());
        ValueUpdate first = watch.next();
        assertThat(first.value()).contains(new BACnetValue.Real(21.5f));
        assertThat(first.source()).isEqualTo(ValueUpdate.Source.POLL);
        eventually(() -> device.subscriptions.get() == 1);
        assertThat(requests(ServiceChoice.SUBSCRIBE_COV)).isEqualTo(1);
        long pid = device.subscribeRequests.get(0)[0];
        notify(pid, 21.5f);
        notify(pid, 23f);
        ValueUpdate change = watch.next();
        assertThat(change.value()).contains(new BACnetValue.Real(23f));
        assertThat(change.source()).isEqualTo(ValueUpdate.Source.COV);
        watch.subscription.cancel();
        eventually(() -> device.subscriptions.get() == 0);
    }

    @Test
    void monitorUsesSubscribeCovPropertyForOtherPropertiesAndIncrements() throws Exception {
        Watch name = new Watch();
        client.monitor(DEVICE, AV1, PropertyReference.of(PropertyIdentifier.OBJECT_NAME), longLifetime())
                .subscribe(name);
        name.next();
        eventually(() -> requests(ServiceChoice.SUBSCRIBE_COV_PROPERTY) == 1);
        watch(MonitorOptions.defaults().cov(CovOptions.defaults().property(PRESENT_VALUE).covIncrement(1f)));
        eventually(() -> requests(ServiceChoice.SUBSCRIBE_COV_PROPERTY) == 2);
        assertThatThrownBy(() -> client.monitor(DEVICE, AV1, PRESENT_VALUE, MonitorOptions.defaults()
                .cov(CovOptions.defaults().property(PropertyReference.of(PropertyIdentifier.OBJECT_NAME)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.monitor(DEVICE, AV1, PropertyReference.of(PropertyIdentifier.ALL),
                MonitorOptions.defaults())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MonitorOptions.defaults().pollInterval(Duration.ofMillis(999)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void monitorReadsOncePerLifetimeInCovMode() throws Exception {
        Watch watch = watch(MonitorOptions.defaults()
                .cov(CovOptions.defaults().lifetime(Duration.ofSeconds(10))));
        assertThat(watch.value()).isEqualTo(21.5f);
        device.put(AV1, PV, new BACnetValue.Real(30f)); // no notification: the subscription was lost silently
        ValueUpdate update = watch.next();
        assertThat(update.value()).contains(new BACnetValue.Real(30f));
        assertThat(update.source()).isEqualTo(ValueUpdate.Source.POLL);
    }

    @Test
    void monitorPollsWhenTheSubscriptionFails() throws Exception {
        List<FakeDevice.Handler> causes = List.of(
                (d, from, req) -> {
                    d.error(from, req, 5, 45);
                    return true;
                },
                (d, from, req) -> {
                    d.send(new Apdu.Reject(req.invokeId(), (int) RejectReason.UNRECOGNIZED_SERVICE.value()), from);
                    return true;
                },
                (d, from, req) -> {
                    d.send(new Apdu.Abort(true, req.invokeId(), (int) AbortReason.OTHER.value()), from);
                    return true;
                },
                (d, from, req) -> true);
        for (FakeDevice.Handler cause : causes) {
            device.put(AV1, PV, new BACnetValue.Real(1f));
            device.handler = (d, from, req) -> req.serviceChoice() == ServiceChoice.SUBSCRIBE_COV
                    && cause.handle(d, from, req);
            Watch watch = watch(longLifetime().pollInterval(Duration.ofSeconds(1)));
            assertThat(watch.value()).isEqualTo(1f);
            device.put(AV1, PV, new BACnetValue.Real(2f));
            assertThat(watch.value()).isEqualTo(2f);
            assertThat(watch.failed).isNotDone();
            watch.subscription.cancel();
        }
    }

    @Test
    void monitorPollsWhenNoSubscriptionIsLeft() throws Exception {
        connect(l -> l.maxCovSubscriptions(0));
        Watch watch = watch(longLifetime().pollInterval(Duration.ofSeconds(1)));
        assertThat(watch.value()).isEqualTo(21.5f);
        device.put(AV1, PV, new BACnetValue.Real(2f));
        assertThat(watch.value()).isEqualTo(2f);
        assertThat(requests(ServiceChoice.SUBSCRIBE_COV)).isZero();
    }

    @Test
    void monitorPublishesAFailureOncePerKind() throws Exception {
        Watch watch = watch(MonitorOptions.defaults().pollOnly().pollInterval(Duration.ofSeconds(1)));
        assertThat(watch.value()).isEqualTo(21.5f);
        device.handler = (d, from, req) -> true;
        assertThat(watch.next().failure()).get().isInstanceOf(BACnetTimeoutException.class);
        eventually(() -> requests(ServiceChoice.READ_PROPERTY) >= 4);
        assertThat(watch.updates).isEmpty();
        device.handler = null;
        assertThat(watch.value()).isEqualTo(21.5f);
        assertThat(requests(ServiceChoice.SUBSCRIBE_COV)).isZero();
    }

    @Test
    void monitorReadsNeverOverlap() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        device.handler = (d, from, req) -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            Thread.sleep(60); // longer than the poll interval
            running.decrementAndGet();
            return false;
        };
        watch(MonitorOptions.defaults().pollOnly().pollInterval(Duration.ofSeconds(1)));
        eventually(() -> requests(ServiceChoice.READ_PROPERTY) >= 4);
        assertThat(most).hasValue(1);
    }

    @Test
    void monitorEndsForAnUnknownDeviceAndAfterClose() throws Exception {
        device.answerWhoIs = false;
        Watch unknown = new Watch();
        client.monitor(DeviceIdentifier.of(77), AV1, PRESENT_VALUE, MonitorOptions.defaults()).subscribe(unknown);
        assertThat(unknown.failed.get(5, TimeUnit.SECONDS)).isInstanceOf(BACnetDeviceNotFoundException.class);
        Watch open = watch(longLifetime());
        open.next();
        client.close();
        assertThat(open.completed.await(5, TimeUnit.SECONDS)).isTrue();
        Watch late = watch(MonitorOptions.defaults());
        assertThat(late.failed.get(5, TimeUnit.SECONDS)).isInstanceOf(BACnetClosedException.class);
    }

    @Test
    void monitorReportsADisconnectAndResumesAfterConnect() throws Exception {
        Watch cov = watch(longLifetime());
        Watch polled = watch(MonitorOptions.defaults().pollOnly().pollInterval(Duration.ofSeconds(1)));
        cov.next();
        polled.next();
        client.disconnect();
        assertThat(cov.next().failure()).get().isInstanceOf(BACnetClosedException.class);
        assertThat(polled.next().failure()).get().isInstanceOf(BACnetClosedException.class);
        Thread.sleep(100);
        assertThat(cov.updates).isEmpty();
        assertThat(polled.updates).isEmpty();
        client.connect();
        assertThat(cov.value()).isEqualTo(21.5f); // read at once, not after the lifetime
        assertThat(polled.value()).isEqualTo(21.5f);
    }

    @Test
    void cancellingAMonitorStopsItsTraffic() throws Exception {
        Watch watch = watch(MonitorOptions.defaults().pollOnly().pollInterval(Duration.ofSeconds(1)));
        watch.next();
        watch.subscription.cancel();
        Thread.sleep(50);
        long before = requests(ServiceChoice.READ_PROPERTY);
        Thread.sleep(100);
        assertThat(requests(ServiceChoice.READ_PROPERTY)).isEqualTo(before);
    }

    @Test
    @Requirement("SEC-DOS-007")
    void monitorsAtOnceAreBounded() throws Exception {
        connect(l -> l.maxMonitors(1));
        Watch first = watch(longLifetime());
        first.next();
        Watch second = watch(longLifetime());
        assertThat(second.failed.get(5, TimeUnit.SECONDS)).isInstanceOf(BACnetOverloadException.class);
        first.subscription.cancel();
        Watch third = watch(longLifetime());
        assertThat(third.value()).isEqualTo(21.5f);
    }

    @Test
    @Requirement({"SEC-DOS-004", "SEC-DOS-007"})
    void monitorBufferDropsTheOldestOrFails() throws Exception {
        for (OverflowPolicy policy : OverflowPolicy.values()) {
            connect(l -> l.notificationBufferSize(1).overflowPolicy(policy));
            device.put(AV1, PV, new BACnetValue.Real(1f));
            Watch watch = new Watch(0);
            client.monitor(DEVICE, AV1, PRESENT_VALUE,
                    MonitorOptions.defaults().pollOnly().pollInterval(Duration.ofSeconds(1))).subscribe(watch);
            eventually(() -> client.statistics().successes() >= 1);
            device.put(AV1, PV, new BACnetValue.Real(2f));
            if (policy == OverflowPolicy.DROP_OLDEST) {
                eventually(() -> client.statistics().covNotificationsDropped() == 1);
                watch.subscription.request(10);
                assertThat(watch.value()).isEqualTo(2f);
            } else {
                assertThat(watch.failed.get(5, TimeUnit.SECONDS)).isInstanceOf(BACnetOverloadException.class);
            }
        }
    }

    @Test
    @Requirement({"SEC-DOS-006", "SEC-DOS-007"})
    void helpersEndAndRecoverWhenTheCallbackExecutorRejects() throws Exception {
        ThreadPoolExecutor callbacks = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), r -> new Thread(r, "app-callback"));
        CountDownLatch release = new CountDownLatch(1);
        try {
            connect(l -> l.propertiesPerRequest(2), b -> b.callbackExecutor(callbacks));
            List<ObjectIdentifier> objects = objectList(10);
            device.handler = noWholeList();
            Watch watch = watch(MonitorOptions.defaults().pollOnly().pollInterval(Duration.ofSeconds(1)));
            assertThat(watch.value()).isEqualTo(21.5f);
            CountDownLatch blocked = new CountDownLatch(1);
            callbacks.execute(() -> {
                blocked.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(blocked.await(5, TimeUnit.SECONDS)).isTrue();
            callbacks.execute(() -> { });
            assertThat(await(client.readObjectList(DEVICE))).isEqualTo(objects);
            assertInOrder(await(client.readBatch(DEVICE, values(9))), 9);
            device.put(AV1, PV, new BACnetValue.Real(5f));
            eventually(() -> client.statistics().overloadRejections() > 0); // the update was dropped
            assertThat(watch.updates).isEmpty();
            release.countDown();
            assertThat(watch.value()).isEqualTo(5f); // unchanged since, but never delivered: published again
        } finally {
            release.countDown();
            client.close();
            callbacks.shutdownNow();
        }
    }

    @Test
    void anUpdateHoldsAValueOrAFailure() {
        assertThatThrownBy(() -> new ValueUpdate(DEVICE, AV1, PRESENT_VALUE, java.util.Optional.empty(),
                java.util.Optional.<BACnetException>empty(), ValueUpdate.Source.POLL, java.time.Instant.now()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
