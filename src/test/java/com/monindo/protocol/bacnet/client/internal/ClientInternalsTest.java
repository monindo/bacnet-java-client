package com.monindo.protocol.bacnet.client.internal;


import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Device cache, bounded Flow subscription, diagnostics and rate limiter, tested directly. */
class ClientInternalsTest {

    private static final Executor DIRECT = Runnable::run;
    private static final CallbackDispatcher DISPATCHER =
            new CallbackDispatcher(DIRECT, null, null, () -> { }, () -> { }, 100);

    private static DiscoveredDevice device(int instance, int port) {
        return new DiscoveredDevice(DeviceIdentifier.of(instance), BACnetAddress.ip(InetAddress.getLoopbackAddress(),
                port), 1476, Segmentation.NONE, 1, Instant.now());
    }

    // ---- DeviceCache --------------------------------------------------------------------------------------------

    @Test
    @Requirement({"SEC-DISC-001", "SEC-DISC-002", "SEC-DOS-004"})
    void deviceCacheOutcomes() {
        DeviceCache c = new DeviceCache(2, Duration.ofHours(1));
        assertThat(c.onIAm(device(1, 1000)).outcome()).isEqualTo(DeviceCache.Outcome.NEW);
        assertThat(c.onIAm(device(1, 1000)).outcome()).isEqualTo(DeviceCache.Outcome.REFRESHED);
        DeviceCache.Update moved = c.onIAm(device(1, 1001));
        assertThat(moved.outcome()).isEqualTo(DeviceCache.Outcome.ADDRESS_CHANGED);
        assertThat(moved.previous().address().socketAddress().getPort()).isEqualTo(1000);

        assertThat(c.putStatic(device(2, 2000))).isTrue();
        assertThat(c.onIAm(device(2, 2000)).outcome()).isEqualTo(DeviceCache.Outcome.STATIC_CONFIRMED);
        assertThat(c.onIAm(device(2, 2001)).outcome()).isEqualTo(DeviceCache.Outcome.STATIC_CONTRADICTED);
        assertThat(c.get(DeviceIdentifier.of(2)).orElseThrow().address().socketAddress().getPort()).isEqualTo(2000);

        // Full: the discovered entry is evicted, the static one kept.
        assertThat(c.onIAm(device(3, 3000)).outcome()).isEqualTo(DeviceCache.Outcome.NEW);
        assertThat(c.get(DeviceIdentifier.of(1))).isEmpty();
        assertThat(c.get(DeviceIdentifier.of(2))).isPresent();
        assertThat(c.size()).isEqualTo(2);

        // Only static entries: nothing can be evicted.
        DeviceCache s = new DeviceCache(1, Duration.ofHours(1));
        assertThat(s.putStatic(device(1, 1))).isTrue();
        assertThat(s.putStatic(device(2, 2))).isFalse();
        assertThat(s.onIAm(device(3, 3)).outcome()).isEqualTo(DeviceCache.Outcome.FULL);
        s.remove(DeviceIdentifier.of(1));
        assertThat(s.size()).isZero();
    }

    @Test
    void deviceCacheExpiry() throws InterruptedException {
        DeviceCache c = new DeviceCache(10, Duration.ofMillis(1));
        c.onIAm(device(1, 1));
        c.onIAm(device(2, 2));
        c.putStatic(device(3, 3));
        Thread.sleep(5);
        assertThat(c.get(DeviceIdentifier.of(1))).isEmpty();
        assertThat(c.onIAm(device(2, 9)).outcome()).isEqualTo(DeviceCache.Outcome.NEW);
        Thread.sleep(5);
        c.sweep();
        assertThat(c.size()).isEqualTo(1);
        assertThat(c.get(DeviceIdentifier.of(3))).isPresent();
    }

    // ---- BoundedSubscription ------------------------------------------------------------------------------------

    private static final class Recorder implements Flow.Subscriber<Integer> {
        final List<Object> signals = new ArrayList<>();
        Flow.Subscription subscription;
        long initial;
        boolean throwOnNext;

        Recorder(long initial) {
            this.initial = initial;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            signals.add("subscribe");
            if (initial > 0) {
                s.request(initial);
            }
        }

        @Override
        public void onNext(Integer item) {
            if (throwOnNext) {
                throw new IllegalStateException("subscriber bug");
            }
            signals.add(item);
        }

        @Override
        public void onError(Throwable t) {
            signals.add(t);
        }

        @Override
        public void onComplete() {
            signals.add("complete");
        }
    }

    private static final class Hooks implements BoundedSubscription.Hooks {
        final AtomicInteger dropped = new AtomicInteger();
        final AtomicInteger failed = new AtomicInteger();

        @Override
        public void dropped() {
            dropped.incrementAndGet();
        }

        @Override
        public void subscriberFailed() {
            failed.incrementAndGet();
        }
    }

    @Test
    @Requirement("SEC-DOS-004")
    void subscriptionHonoursDemandAndDropsOldest() {
        Recorder r = new Recorder(0);
        Hooks hooks = new Hooks();
        AtomicInteger cancelled = new AtomicInteger();
        BoundedSubscription<Integer> s = new BoundedSubscription<>(r, DISPATCHER, 2, OverflowPolicy.DROP_OLDEST,
                cancelled::incrementAndGet, hooks);
        s.start();
        s.offer(1);
        s.offer(2);
        s.offer(3); // drops 1
        assertThat(r.signals).containsExactly("subscribe");
        r.subscription.request(1);
        assertThat(r.signals).containsExactly("subscribe", 2);
        r.subscription.request(Long.MAX_VALUE);
        r.subscription.request(Long.MAX_VALUE); // no overflow of the demand counter
        assertThat(r.signals).containsExactly("subscribe", 2, 3);
        assertThat(hooks.dropped).hasValue(1);
        s.complete();
        assertThat(r.signals).endsWith("complete");
        assertThat(s.offer(4)).isFalse();
        assertThat(cancelled).hasValue(1);
        assertThat(s.isActive()).isFalse();
    }

    @Test
    void subscriptionFailPolicySignalsOverload() {
        Recorder r = new Recorder(0);
        Hooks hooks = new Hooks();
        BoundedSubscription<Integer> s = new BoundedSubscription<>(r, DISPATCHER, 1, OverflowPolicy.FAIL, null, hooks);
        s.start();
        s.offer(1);
        s.offer(2);
        assertThat(r.signals).hasSize(2);
        assertThat(r.signals.get(1)).isInstanceOf(BACnetOverloadException.class);
    }

    @Test
    void nonPositiveRequestIsAnError() {
        Recorder r = new Recorder(0);
        BoundedSubscription<Integer> s = new BoundedSubscription<>(r, DISPATCHER, 4, OverflowPolicy.DROP_OLDEST, null,
                new Hooks());
        s.start();
        r.subscription.request(0);
        assertThat(r.signals.get(1)).isInstanceOf(IllegalArgumentException.class);
        r.subscription.request(1); // ignored after termination
    }

    @Test
    void throwingSubscriberIsCancelledAndReported() {
        Recorder r = new Recorder(10);
        r.throwOnNext = true;
        Hooks hooks = new Hooks();
        AtomicInteger cancelled = new AtomicInteger();
        BoundedSubscription<Integer> s = new BoundedSubscription<>(r, DISPATCHER, 4, OverflowPolicy.DROP_OLDEST,
                cancelled::incrementAndGet, hooks);
        s.start();
        s.offer(1);
        assertThat(hooks.failed).hasValue(1);
        assertThat(cancelled).hasValue(1);
        assertThat(s.offer(2)).isFalse();
    }

    @Test
    void cancelStopsDelivery() {
        Recorder r = new Recorder(10);
        AtomicInteger cancelled = new AtomicInteger();
        BoundedSubscription<Integer> s = new BoundedSubscription<>(r, DISPATCHER, 4, OverflowPolicy.DROP_OLDEST,
                cancelled::incrementAndGet, new Hooks());
        s.start();
        r.subscription.cancel();
        r.subscription.cancel();
        assertThat(s.offer(1)).isFalse();
        assertThat(cancelled).hasValue(1);
        s.error(new IllegalStateException());
        assertThat(r.signals).containsExactly("subscribe");
    }

    @Test
    @Requirement("SEC-DOS-004")
    void hotPublisherBoundsSubscribersAndCompletes() {
        Hooks hooks = new Hooks();
        HotPublisher<Integer> p = new HotPublisher<>(DISPATCHER, 4, OverflowPolicy.DROP_OLDEST, 1, hooks);
        Recorder a = new Recorder(10);
        Recorder b = new Recorder(10);
        p.subscribe(a);
        p.subscribe(b);
        assertThat(b.signals.get(1)).isInstanceOf(BACnetOverloadException.class);
        p.publish(7);
        assertThat(a.signals).containsExactly("subscribe", 7);
        assertThat(p.subscriberCount()).isEqualTo(1);
        p.complete();
        assertThat(a.signals).endsWith("complete");
        Recorder late = new Recorder(1);
        p.subscribe(late);
        assertThat(late.signals.get(1)).isInstanceOf(com.monindo.protocol.bacnet.BACnetClosedException.class);
    }

    @Test
    void aSubscriberThatComesDuringTheCloseGetsTheEnd() throws Exception {
        HotPublisher<Integer> p = new HotPublisher<>(DISPATCHER, 4, OverflowPolicy.DROP_OLDEST, 1, new Hooks());
        Recorder r = new Recorder(1);
        Thread t = new Thread(() -> p.subscribe(r));
        synchronized (p) {
            t.start();
            while (t.getState() != Thread.State.BLOCKED) {
                Thread.onSpinWait();
            }
            p.complete();
        }
        t.join(5_000);
        assertThat(r.signals).hasSize(2);
        assertThat(r.signals.get(1)).isInstanceOf(com.monindo.protocol.bacnet.BACnetClosedException.class);
        assertThat(p.subscriberCount()).isZero();
    }
}
