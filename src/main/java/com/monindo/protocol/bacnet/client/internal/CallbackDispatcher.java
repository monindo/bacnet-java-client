package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticListener;
import com.monindo.protocol.bacnet.support.Diagnostics;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * Hands work that reaches application code to the callback executor, and says what happens when that executor refuses
 * it. Application code never runs on the thread that offered the work, which can be the receive thread.
 *
 * <ul>
 * <li>A completion is never lost: it moves to one library-owned fallback thread.</li>
 * <li>A Flow item is dropped and counted by {@link BoundedSubscription}; its {@code onSubscribe}, {@code onError} and
 * {@code onComplete} move to the fallback thread, because no later signal would replace them.</li>
 * <li>The events that report this are delivered on the fallback thread.</li>
 * </ul>
 *
 * <p>The fallback queue never refuses a task: a refusal would leave a future pending for ever. It is bounded at
 * admission instead. While it holds {@value #FALLBACK_CAPACITY} tasks or more, new operations fail at once
 * ({@link #saturated()}), so it grows only by the operations that were already pending. Peers cannot add to it.
 */
final class CallbackDispatcher {

    /** Waiting fallback tasks from which new operations are refused. */
    static final int FALLBACK_CAPACITY = 1_000;
    private static final long IDLE_MILLIS = 200;

    private final Executor executor;
    private final ThreadPoolExecutor fallback;
    private final Diagnostics events;
    private volatile boolean closing;

    CallbackDispatcher(Executor executor, ThreadFactory threadFactory, DiagnosticListener listener,
                       Runnable suppressed, Runnable listenerFailures, int eventsPerSecond) {
        this.executor = executor;
        // One thread, started on demand and ended when idle: nothing to shut down, and it stays usable after close().
        this.fallback = new ThreadPoolExecutor(1, 1, IDLE_MILLIS, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
                threadFactory != null ? threadFactory : Thread.ofPlatform().daemon().name("bacnet-fallback").factory());
        fallback.allowCoreThreadTimeOut(true);
        this.events = new Diagnostics(listener, this::offerOrFallBack, suppressed, listenerFailures, eventsPerSecond);
    }

    private void offerOrFallBack(Runnable task) {
        try {
            executor.execute(task);
        } catch (RuntimeException e) {
            fallback.execute(task);
        }
    }

    /** Offers a Flow drain to the callback executor; {@code false} if the executor refuses it. */
    boolean offer(Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (RuntimeException e) {
            // RejectedExecutionException, or whatever else a supplied executor throws instead.
            return false;
        }
    }

    /** Runs a completion on the callback executor, or on the fallback thread if the executor refuses it. */
    void completion(Runnable task) {
        if (!offer(task)) {
            report("callback executor refused a completion; it runs on the fallback thread");
            fallback.execute(task);
        }
    }

    /**
     * Handles the outcome of a future that the library completes on a thread it does not choose. An outcome that is
     * already there is handled on the calling thread; a later one goes through {@link #completion(Runnable)}, whatever
     * thread completes the future.
     */
    <T> void whenDone(CompletableFuture<T> future, BiConsumer<? super T, ? super Throwable> handler) {
        if (future.isDone()) {
            future.whenComplete(handler);
        } else {
            future.whenComplete((value, error) -> completion(() -> handler.accept(value, error)));
        }
    }

    /** Runs a terminal or first Flow signal on the fallback thread. */
    void fallBack(Runnable task) {
        fallback.execute(task);
    }

    void signalsDropped(int count) {
        report("callback executor refused a Flow signal; " + count + " item(s) dropped");
    }

    boolean saturated() {
        return fallback.getQueue().size() >= FALLBACK_CAPACITY;
    }

    /** The failure of an operation refused because {@link #saturated()}. */
    BACnetOverloadException refusal() {
        String detail = FALLBACK_CAPACITY + " callbacks are waiting for the fallback thread";
        report(detail + "; operation refused");
        return new BACnetOverloadException(detail);
    }

    /** The client is closing: its executor shutting down is expected and not reported. */
    void closing() {
        closing = true;
    }

    private void report(String detail) {
        if (!closing) {
            events.emit(Kind.OVERLOAD, null, detail);
        }
    }
}
