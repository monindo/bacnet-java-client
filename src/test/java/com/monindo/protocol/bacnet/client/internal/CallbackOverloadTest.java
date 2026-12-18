package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A callback executor that is blocked, with a full queue, and therefore rejects. No application code may then run on
 * the receive thread: completions move to the fallback thread, Flow items are dropped and counted.
 */
@Timeout(30)
class CallbackOverloadTest {

    private static final String FALLBACK = "bacnet-fallback";
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(1001);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

    private FakeDevice device;
    private BACnetClient client;
    private ThreadPoolExecutor callbacks;
    private CountDownLatch release;
    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
    /** Threads that ran code of this test from inside the library. */
    private final List<String> threads = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(1001);
        device.put(AV1, PropertyIdentifier.PRESENT_VALUE.value(), new BACnetValue.Real(21.5f));
        callbacks = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1),
                r -> new Thread(r, "app-callback"));
        client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(device.port())
                .apduTimeout(Duration.ofSeconds(5)).retries(0).resolveTimeout(Duration.ofMillis(300))
                .limits(ClientLimits.builder().maxQueuedPerDevice(2_000).build())
                .callbackExecutor(callbacks)
                .diagnosticListener(e -> {
                    if (e.detail().startsWith("callback executor")) {
                        threads.add(Thread.currentThread().getName());
                    }
                    events.add(e);
                }).build();
        client.connect();
        client.registerDevice(DEVICE, device.address(), 1476);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (release != null) {
            release.countDown();
        }
        client.close();
        device.close();
        callbacks.shutdownNow();
        assertThat(threads).allMatch(t -> t.equals("app-callback") || t.equals(FALLBACK)
                || t.equals(Thread.currentThread().getName()));
        assertThat(device.handlerFailures).isEmpty();
    }

    /** Blocks the only callback thread and fills its queue: the next task is rejected. */
    private void overload() throws Exception {
        release = new CountDownLatch(1);
        CountDownLatch gate = release;
        CountDownLatch running = new CountDownLatch(1);
        callbacks.execute(() -> {
            running.countDown();
            awaitQuietly(gate);
        });
        assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
        callbacks.execute(() -> { });
        assertThatThrownBy(() -> callbacks.execute(() -> { })).isInstanceOf(RejectedExecutionException.class);
    }

    private void relieve() throws Exception {
        release.countDown();
        for (int i = 0; i < 250 && (callbacks.getActiveCount() > 0 || !callbacks.getQueue().isEmpty()); i++) {
            Thread.sleep(20);
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean eventually(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 250; i++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    /** Records the thread that runs the dependent of a stage that is still pending. */
    private <T> CompletableFuture<T> watched(CompletionStage<T> stage) {
        CompletableFuture<T> future = stage.toCompletableFuture();
        assertThat(future).isNotDone();
        return future.whenComplete((v, e) -> threads.add(Thread.currentThread().getName()));
    }

    private boolean overloadReported() throws InterruptedException {
        return eventually(() -> events.stream().anyMatch(e -> e.kind() == DiagnosticEvent.Kind.OVERLOAD
                && e.detail().startsWith("callback executor refused")));
    }

    private static Throwable failureOf(CompletableFuture<?> f) throws Exception {
        try {
            f.get(10, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        }
    }

    // ---- completions --------------------------------------------------------------------------------------------

    @Test
    @Requirement("SEC-DOS-006")
    void answersCompleteOnTheFallbackThreadWhenTheExecutorRejects() throws Exception {
        CountDownLatch answer = new CountDownLatch(1);
        device.handler = (d, from, req) -> {
            answer.await();
            return false;
        };
        CompletableFuture<BACnetValue> read =
                watched(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE));
        overload();
        answer.countDown();
        assertThat(read.get(10, TimeUnit.SECONDS)).isEqualTo(new BACnetValue.Real(21.5f));
        assertThat(threads).contains(FALLBACK);
        assertThat(overloadReported()).isTrue();
    }

    @Test
    @Requirement("SEC-DOS-006")
    void timeoutsResolutionsDiscoveriesAndBbmdRequestsStillEnd() throws Exception {
        device.handler = (d, from, req) -> true; // silent
        device.answerWhoIs = false;
        overload();
        BACnetClient c = client;
        DeviceIdentifier silent = DeviceIdentifier.of(1002);
        c.registerDevice(silent, device.address(), 1476);
        CompletableFuture<?> unknown = watched(c.resolve(DeviceIdentifier.of(77)));
        CompletableFuture<?> discovery = watched(c.discover(Duration.ofMillis(100)));
        CompletableFuture<?> table = watched(c.readBroadcastDistributionTable(device.socketAddress()));
        assertThat(failureOf(unknown)).isInstanceOf(BACnetDeviceNotFoundException.class);
        assertThat(failureOf(discovery)).isNull();
        assertThat(failureOf(table)).isInstanceOf(BACnetTimeoutException.class);
        CompletableFuture<?> read = watched(c.readProperty(silent, AV1, PropertyIdentifier.PRESENT_VALUE));
        assertThat(failureOf(read)).isInstanceOf(BACnetTimeoutException.class);
        assertThat(threads).contains(FALLBACK).doesNotContain("app-callback");
    }

    @Test
    @Requirement("SEC-DOS-006")
    void aBlockedFallbackDoesNotStallReceptionAndNewOperationsAreThenRefused() throws Exception {
        device.handler = (d, from, req) -> true;
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch unblock = new CountDownLatch(1);
        List<CompletableFuture<?>> pending = new ArrayList<>();
        Failures monitor = new Failures();
        for (int i = 0; i < CallbackDispatcher.FALLBACK_CAPACITY + 8; i++) {
            pending.add(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE).toCompletableFuture()
                    .whenComplete((v, e) -> {
                        threads.add(Thread.currentThread().getName());
                        if (Thread.currentThread().getName().equals(FALLBACK)) {
                            blocked.countDown();
                            awaitQuietly(unblock);
                        }
                    }));
        }
        overload();
        try {
            client.disconnect(); // fails them all while the executor rejects
            assertThat(blocked.await(5, TimeUnit.SECONDS)).isTrue();
            client.connect();
            long received = client.statistics().datagramsReceived();
            InetSocketAddress at = ((DefaultBACnetClient) client).localAddress();
            device.sendIAm(at);
            assertThat(eventually(() -> client.statistics().datagramsReceived() > received)).isTrue();

            CompletableFuture<?> refused = client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)
                    .toCompletableFuture();
            assertThat(refused).isCompletedExceptionally();
            assertThat(failureOf(refused)).isInstanceOf(BACnetOverloadException.class);
            assertThat(client.discover(Duration.ofMillis(100)).toCompletableFuture()).isCompletedExceptionally();
            assertThat(client.statistics().overloadRejections()).isGreaterThanOrEqualTo(2);
            assertThat(failureOf(client.readObjectList(DEVICE).toCompletableFuture()))
                    .isInstanceOf(BACnetOverloadException.class);
            assertThat(failureOf(client.readBatch(DEVICE, List.of(
                    ReadAccessSpecification.of(AV1, PropertyIdentifier.PRESENT_VALUE))).toCompletableFuture()))
                    .isInstanceOf(BACnetOverloadException.class);
            client.monitor(DEVICE, AV1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                    MonitorOptions.defaults()).subscribe(monitor);
        } finally {
            unblock.countDown();
        }
        for (CompletableFuture<?> f : pending) {
            assertThat(failureOf(f)).isNotNull();
        }
        // The refusal of a monitor is a Flow signal: it waits for the fallback thread.
        assertThat(monitor.failure.get(5, TimeUnit.SECONDS)).isInstanceOf(BACnetOverloadException.class);
        assertThat(threads).doesNotContain("app-callback");
    }

    private static final class Failures implements Flow.Subscriber<ValueUpdate> {
        final CompletableFuture<Throwable> failure = new CompletableFuture<>();

        @Override
        public void onSubscribe(Flow.Subscription s) {
        }

        @Override
        public void onNext(ValueUpdate item) {
        }

        @Override
        public void onError(Throwable t) {
            failure.complete(t);
        }

        @Override
        public void onComplete() {
        }
    }

    // ---- Flow signals -------------------------------------------------------------------------------------------

    private final class Collect implements Flow.Subscriber<CovNotification> {
        final LinkedBlockingQueue<CovNotification> items = new LinkedBlockingQueue<>();
        final CountDownLatch subscribed = new CountDownLatch(1);
        final CountDownLatch completed = new CountDownLatch(1);

        @Override
        public void onSubscribe(Flow.Subscription s) {
            threads.add(Thread.currentThread().getName());
            s.request(Long.MAX_VALUE);
            subscribed.countDown();
        }

        @Override
        public void onNext(CovNotification item) {
            threads.add(Thread.currentThread().getName());
            items.add(item);
        }

        @Override
        public void onError(Throwable t) {
            threads.add(Thread.currentThread().getName());
        }

        @Override
        public void onComplete() {
            threads.add(Thread.currentThread().getName());
            completed.countDown();
        }
    }

    private void notify(long processId, float value) throws Exception {
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.UNCONFIRMED_COV_NOTIFICATION,
                CovCodec.encodeCovNotification(processId, device.deviceId, AV1, 60,
                        List.of(PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                                new BACnetValue.Real(value))), 1476)),
                ((DefaultBACnetClient) client).localAddress());
    }

    @Test
    @Requirement("SEC-DOS-006")
    void covNotificationsAreDroppedCountedAndTheSubscriptionRecovers() throws Exception {
        Collect sub = new Collect();
        client.subscribeCov(DEVICE, AV1).subscribe(sub);
        assertThat(sub.subscribed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(eventually(() -> !device.subscribeRequests.isEmpty())).isTrue();
        long pid = device.subscribeRequests.get(0)[0];
        // The "subscribed" event goes through the same small executor: a notification sent while it runs could be
        // refused and dropped. Wait until the subscription is established and the executor is idle.
        assertThat(eventually(() -> events.stream().anyMatch(e -> e.kind() == DiagnosticEvent.Kind.COV_SUBSCRIPTION
                && e.detail().startsWith("subscribed")) && callbacks.getActiveCount() == 0
                && callbacks.getQueue().isEmpty())).isTrue();
        notify(pid, 1f);
        assertThat(sub.items.poll(5, TimeUnit.SECONDS)).isNotNull();

        overload();
        notify(pid, 2f);
        notify(pid, 3f);
        assertThat(eventually(() -> client.statistics().covNotificationsDropped() == 2)).isTrue();
        assertThat(sub.items).isEmpty();
        assertThat(overloadReported()).isTrue();

        relieve();
        notify(pid, 4f);
        CovNotification next = sub.items.poll(5, TimeUnit.SECONDS);
        assertThat(next).isNotNull();
        assertThat(next.values().get(0).value()).isEqualTo(new BACnetValue.Real(4f));
        assertThat(client.statistics().covNotificationsDropped()).isEqualTo(2);
    }

    @Test
    @Requirement("SEC-DOS-006")
    void subscribeAndCompleteAreNotLostWhenTheExecutorRejects() throws Exception {
        overload();
        Collect sub = new Collect();
        client.subscribeCov(DEVICE, AV1).subscribe(sub);
        assertThat(sub.subscribed.await(5, TimeUnit.SECONDS)).isTrue();
        client.close();
        assertThat(sub.completed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(threads).contains(FALLBACK).doesNotContain("app-callback");
    }

    // ---- the pieces ---------------------------------------------------------------------------------------------

    /** An executor that runs on the caller, or rejects. */
    private static final class Switch implements Executor {
        volatile boolean full;

        @Override
        public void execute(Runnable task) {
            if (full) {
                throw new RejectedExecutionException("full");
            }
            task.run();
        }
    }

    private static CallbackDispatcher dispatcher(Executor executor) {
        return new CallbackDispatcher(executor, null, e -> { }, () -> { }, () -> { }, 100);
    }

    @Test
    @Requirement("SEC-DOS-006")
    void aRejectedDrainDropsOnlyWhatWasDueAndReleasesTheSubscription() throws Exception {
        Switch executor = new Switch();
        List<Object> signals = new CopyOnWriteArrayList<>();
        Flow.Subscription[] subscription = new Flow.Subscription[1];
        CountDownLatch failed = new CountDownLatch(1);
        AtomicInteger dropped = new AtomicInteger();
        BoundedSubscription<Integer> s = new BoundedSubscription<>(new Flow.Subscriber<Integer>() {
            @Override
            public void onSubscribe(Flow.Subscription sub) {
                subscription[0] = sub;
            }

            @Override
            public void onNext(Integer item) {
                signals.add(item);
            }

            @Override
            public void onError(Throwable t) {
                signals.add(Thread.currentThread().getName());
                failed.countDown();
            }

            @Override
            public void onComplete() {
            }
        }, dispatcher(executor), 4, OverflowPolicy.DROP_OLDEST, null, new BoundedSubscription.Hooks() {
            @Override
            public void dropped() {
                dropped.incrementAndGet();
            }

            @Override
            public void subscriberFailed() {
            }
        });
        s.start();
        s.offer(1); // no demand: buffered
        executor.full = true;
        s.offer(2);
        assertThat(dropped).hasValue(0);
        subscription[0].request(1); // one item due: dropped
        assertThat(dropped).hasValue(1);
        executor.full = false;
        s.offer(3);
        assertThat(signals).containsExactly(2);
        executor.full = true;
        s.error(new IllegalStateException());
        assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(signals).containsExactly(2, FALLBACK);
    }

    @Test
    @Requirement("SEC-DOS-006")
    void anyExecutorFailureCountsAsRejectionAndTheFallbackNeverRefuses() throws Exception {
        CallbackDispatcher d = dispatcher(task -> {
            throw new IllegalStateException("broken executor");
        });
        CountDownLatch unblock = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(CallbackDispatcher.FALLBACK_CAPACITY + 2);
        List<String> ranOn = new CopyOnWriteArrayList<>();
        assertThat(d.saturated()).isFalse();
        for (int i = 0; i < CallbackDispatcher.FALLBACK_CAPACITY + 2; i++) {
            d.completion(() -> {
                awaitQuietly(unblock);
                ranOn.add(Thread.currentThread().getName());
                done.countDown();
            });
        }
        assertThat(d.saturated()).isTrue();
        unblock.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(ranOn).containsOnly(FALLBACK);
        assertThat(d.saturated()).isFalse();
    }
}
