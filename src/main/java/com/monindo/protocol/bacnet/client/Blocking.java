package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Blocking wait for the result of a client operation, for code that does not work with stages. */
public final class Blocking {

    private static final Duration MAX_WAIT = Duration.ofNanos(Long.MAX_VALUE);

    private Blocking() {
    }

    /**
     * Waits at most {@code timeout} for the result of {@code stage}. When the time is over, or the thread is
     * interrupted, the operation is cancelled.
     *
     * <p>Never call this from a callback of the client (a stage action, {@code onNext}, a diagnostic listener): the
     * callback executor has few threads, and the awaited result may need one of them.
     *
     * @param <T>     the type of the result
     * @param stage   the stage of an operation of the client
     * @param timeout longest wait, positive
     * @return the result of the stage
     * @throws BACnetException        the failure of the operation, or {@link BACnetTimeoutException} (with 0 attempts)
     *                                when the time is over
     * @throws InterruptedException   when the waiting thread is interrupted
     */
    public static <T> T await(CompletionStage<T> stage, Duration timeout)
            throws BACnetException, InterruptedException {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        CompletableFuture<T> future = stage.toCompletableFuture();
        try {
            long nanos = (timeout.compareTo(MAX_WAIT) < 0 ? timeout : MAX_WAIT).toNanos();
            return future.get(nanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(false);
            throw new BACnetTimeoutException("no result after " + timeout, 0);
        } catch (InterruptedException e) {
            future.cancel(false);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            while (cause instanceof CompletionException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            if (cause instanceof BACnetException failure) {
                throw failure;
            }
            if (cause instanceof RuntimeException || cause instanceof Error) {
                Blocking.<RuntimeException>rethrow(cause);
            }
            throw new CompletionException(cause);
        }
    }

    /** Throws an unchecked failure of the operation as it is. */
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void rethrow(Throwable unchecked) throws E {
        throw (E) unchecked;
    }
}
