package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
import java.util.ArrayDeque;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A {@link Flow.Subscription} with a bounded buffer. Signals to the subscriber are serialised (one drain at a time),
 * honour demand, and start with {@code onSubscribe}. When the callback executor refuses a drain, the items due are
 * dropped and counted, and {@code onSubscribe}, {@code onError} and {@code onComplete} run on the fallback thread. A subscriber that throws is cancelled and
 * reported. {@code request(n <= 0)} fails the subscription with {@link IllegalArgumentException} (Reactive Streams
 * rule 3.9).
 */
final class BoundedSubscription<T> implements Flow.Subscription {

    /** Hooks into the client's statistics and diagnostics. */
    interface Hooks {
        void dropped();

        void subscriberFailed();

        /** {@code count} items dropped because the callback executor refused to signal them. */
        default void overloaded(int count) {
            for (int i = 0; i < count; i++) {
                dropped();
            }
        }
    }

    private final Flow.Subscriber<? super T> subscriber;
    private final CallbackDispatcher dispatcher;
    private final int capacity;
    private final OverflowPolicy policy;
    private final Runnable onCancel;
    private final Hooks hooks;
    private final ArrayDeque<T> queue = new ArrayDeque<>();
    private final AtomicInteger wip = new AtomicInteger();
    private final AtomicBoolean cancelHookRun = new AtomicBoolean();
    private long demand;
    private boolean cancelled;
    private boolean started;
    private boolean completeRequested;
    private Throwable error;
    private boolean terminated;

    BoundedSubscription(Flow.Subscriber<? super T> subscriber, CallbackDispatcher dispatcher, int capacity, OverflowPolicy policy,
                        Runnable onCancel, Hooks hooks) {
        this.subscriber = subscriber;
        this.dispatcher = dispatcher;
        this.capacity = capacity;
        this.policy = policy;
        this.onCancel = onCancel;
        this.hooks = hooks;
    }

    /** Delivers {@code onSubscribe}. Call once, after the subscription is registered. */
    void start() {
        drain();
    }

    @Override
    public void request(long n) {
        synchronized (this) {
            if (cancelled || terminated) {
                return;
            }
            if (n <= 0) {
                error = new IllegalArgumentException("non-positive request (Reactive Streams rule 3.9)");
            } else {
                demand = demand + n < 0 ? Long.MAX_VALUE : demand + n;
            }
        }
        drain();
    }

    @Override
    public void cancel() {
        synchronized (this) {
            cancelled = true;
            queue.clear();
        }
        runCancelHook();
    }

    private void runCancelHook() {
        if (cancelHookRun.compareAndSet(false, true) && onCancel != null) {
            onCancel.run();
        }
    }

    /** Buffers an item; {@code false} if the subscription is over. Applies the overflow policy when full. */
    boolean offer(T item) {
        synchronized (this) {
            if (cancelled || terminated || error != null || completeRequested) {
                return false;
            }
            if (queue.size() >= capacity) {
                if (policy == OverflowPolicy.DROP_OLDEST) {
                    queue.poll();
                    hooks.dropped();
                } else {
                    queue.clear();
                    error = new BACnetOverloadException("subscriber buffer of " + capacity + " items overflowed");
                    hooks.dropped();
                }
            }
            if (error == null) {
                queue.add(item);
            }
        }
        drain();
        return true;
    }

    /** Signals {@code onComplete} once the buffered items are delivered. */
    void complete() {
        synchronized (this) {
            completeRequested = true;
        }
        drain();
    }

    /** Signals {@code onError} (buffered items are discarded). */
    void error(Throwable t) {
        synchronized (this) {
            if (error == null) {
                error = t;
                queue.clear();
            }
        }
        drain();
    }

    synchronized boolean isActive() {
        return !cancelled && !terminated;
    }

    private void drain() {
        if (wip.getAndIncrement() != 0) {
            return;
        }
        if (!dispatcher.offer(this::drainLoop)) {
            refused();
        }
    }

    /**
     * The callback executor refused the drain. Runs on the calling thread, which can be the receive thread: it calls no
     * application code. Drops the items that were due; if a signal that nothing would repeat is pending, keeps the drain
     * ({@code wip}) and hands it to the fallback thread, else releases it so that the next call drains again.
     */
    private void refused() {
        int missed = 1;
        do {
            int lost = 0;
            boolean lifecycle = false;
            synchronized (this) {
                if (!cancelled && !terminated) {
                    lifecycle = !started || error != null || completeRequested;
                    long due = completeRequested ? queue.size() : Math.min(demand, queue.size());
                    for (; lost < due; lost++) {
                        queue.poll();
                    }
                }
            }
            if (lost > 0) {
                hooks.overloaded(lost);
                dispatcher.signalsDropped(lost);
            }
            if (lifecycle) {
                dispatcher.fallBack(this::drainLifecycle);
                return;
            }
            missed = wip.addAndGet(-missed);
        } while (missed != 0);
    }

    /** On the fallback thread: {@code onSubscribe} and the terminal signal, never an item. */
    private void drainLifecycle() {
        int missed = 1;
        do {
            if (!subscribeSignal()) {
                return;
            }
            Throwable failure = null;
            boolean finish = false;
            synchronized (this) {
                if (!cancelled && !terminated) {
                    failure = error;
                    finish = failure == null && completeRequested && queue.isEmpty();
                    terminated = failure != null || finish;
                }
            }
            if (failure != null) {
                terminal(failure);
            } else if (finish) {
                terminal(null);
            }
            missed = wip.addAndGet(-missed);
        } while (missed != 0);
        boolean due;
        synchronized (this) {
            due = !cancelled && !terminated && (completeRequested || demand > 0 && !queue.isEmpty());
        }
        if (due) {
            drain(); // items that arrived meanwhile: offered to the callback executor again
        }
    }

    /** {@code onSubscribe}, once; {@code false} if the subscriber threw. */
    private boolean subscribeSignal() {
        synchronized (this) {
            if (started) {
                return true;
            }
            started = true;
        }
        return signal(() -> subscriber.onSubscribe(this));
    }

    private void terminal(Throwable failure) {
        if (failure != null) {
            signal(() -> subscriber.onError(failure));
        } else {
            signal(subscriber::onComplete);
        }
        runCancelHook();
    }

    private void drainLoop() {
        int missed = 1;
        do {
            if (!subscribeSignal()) {
                return;
            }
            while (true) {
                T item = null;
                Throwable failure = null;
                boolean finish = false;
                synchronized (this) {
                    if (cancelled || terminated) {
                        break;
                    }
                    if (error != null) {
                        failure = error;
                        terminated = true;
                    } else if (demand > 0 && !queue.isEmpty()) {
                        item = queue.poll();
                        demand--;
                    } else if (completeRequested && queue.isEmpty()) {
                        terminated = true;
                        finish = true;
                    } else {
                        break;
                    }
                }
                if (failure != null || finish) {
                    terminal(failure);
                    break;
                }
                T next = item;
                if (!signal(() -> subscriber.onNext(next))) {
                    break;
                }
            }
            missed = wip.addAndGet(-missed);
        } while (missed != 0);
    }

    /** Runs a subscriber callback; on exception cancels the subscription and reports it. */
    private boolean signal(Runnable callback) {
        try {
            callback.run();
            return true;
        } catch (RuntimeException e) {
            synchronized (this) {
                cancelled = true;
                queue.clear();
            }
            hooks.subscriberFailed();
            runCancelHook();
            return false;
        }
    }
}
