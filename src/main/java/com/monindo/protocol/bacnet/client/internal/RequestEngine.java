package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.EncodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.support.FrameRedaction;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.tsm.Frames;
import com.monindo.protocol.bacnet.tsm.TransactionManager;
import com.monindo.protocol.bacnet.tsm.TsmEvents;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * What every client service needs: device resolution, confirmed requests, broadcasts and completion of the
 * application's futures on the callback executor.
 */
final class RequestEngine {

    private final ClientConfig config;
    private final ClientLimits limits;
    private final DecodeLimits decodeLimits;
    private final DefaultBACnetNode node;
    private final ScheduledExecutorService scheduler;
    private final CallbackDispatcher dispatcher;
    private final Stats stats;
    private final Diagnostics diagnostics;
    private final DeviceCache cache;
    private final TsmEvents tsmEvents;
    private final BooleanSupplier connected;
    private final Map<Integer, CompletableFuture<DiscoveredDevice>> resolutions = new ConcurrentHashMap<>();
    /** Guards the check-then-insert of {@link #resolutions} (its size bound); removals need no lock. */
    private final Object resolutionsLock = new Object();

    RequestEngine(ClientConfig config, DecodeLimits decodeLimits, DefaultBACnetNode node, Stats stats,
                  Diagnostics diagnostics, DeviceCache cache, TsmEvents tsmEvents, BooleanSupplier connected,
                  CallbackDispatcher dispatcher) {
        this.config = config;
        this.limits = config.limits();
        this.decodeLimits = decodeLimits;
        this.node = node;
        this.scheduler = node.scheduler();
        this.dispatcher = dispatcher;
        this.stats = stats;
        this.diagnostics = diagnostics;
        this.cache = cache;
        this.tsmEvents = tsmEvents;
        this.connected = connected;
    }

    boolean isConnected() {
        return connected.getAsBoolean();
    }

    /** The cached binding of a device. */
    Optional<DiscoveredDevice> binding(DeviceIdentifier device) {
        return cache.get(device);
    }

    DecodeLimits decodeLimits() {
        return decodeLimits;
    }

    /** An I-Am from {@code instance}: completes the pending resolution of that device, if any. */
    void located(int instance, DiscoveredDevice binding) {
        CompletableFuture<DiscoveredDevice> pending = resolutions.remove(instance);
        if (pending != null) {
            completeLater(pending, binding, null);
        }
    }

    /** Fails every pending resolution. */
    void failResolutions(BACnetException reason) {
        for (Integer key : new ArrayList<>(resolutions.keySet())) {
            CompletableFuture<DiscoveredDevice> f = resolutions.remove(key);
            if (f != null) {
                completeLater(f, null, reason);
            }
        }
    }

    /** The node's link while the client is connected, or {@code null}. */
    Link link() {
        return isConnected() ? node.link() : null;
    }

    /**
     * Why the client may not initiate a request now, or {@code null}: it is not connected, or a
     * DeviceCommunicationControl received by the server of its node forbids it.
     */
    BACnetException refusal() {
        if (!isConnected()) {
            return new BACnetClosedException("client not connected");
        }
        if (node.communicationState() != CommunicationState.ENABLED) {
            return new BACnetTransportException("communication disabled by DeviceCommunicationControl", null);
        }
        return null;
    }

    /** A service broadcast to every network (DNET 0xFFFF). */
    void broadcast(int service, byte[] params) throws BACnetException {
        send(Frames.broadcast(true, new Apdu.UnconfirmedRequest(service, params)));
    }

    /** A service broadcast to one remote network, which routers forward. */
    void broadcast(int network, int service, byte[] params) throws BACnetException {
        send(Frames.broadcast(network, new Apdu.UnconfirmedRequest(service, params)));
    }

    /** A network-layer message without payload, broadcast on the local network. */
    void networkMessage(int messageType) throws BACnetException {
        send(Frames.networkMessage(messageType, new byte[0]));
    }

    private void send(byte[] datagram) throws BACnetException {
        BACnetException refused = refusal();
        Link t = link();
        if (refused != null) {
            throw refused;
        }
        if (t == null) {
            throw new BACnetClosedException("client not connected");
        }
        try {
            t.broadcast(datagram);
            stats.datagramsSent.increment();
        } catch (IOException | RuntimeException e) { // a channel reports some failures unchecked
            stats.networkErrors.increment();
            diagnostics.emit(Kind.NETWORK_ERROR, null, "broadcast failed: " + e.getClass().getSimpleName());
            throw new BACnetTransportException("broadcast failed", e);
        }
    }

    CompletableFuture<DiscoveredDevice> resolveInternal(DeviceIdentifier device) {
        Optional<DiscoveredDevice> known = cache.get(device);
        if (known.isPresent()) {
            return CompletableFuture.completedFuture(known.get());
        }
        if (!isConnected()) {
            return CompletableFuture.failedFuture(new BACnetClosedException("client not connected"));
        }
        CompletableFuture<DiscoveredDevice> f;
        boolean fresh = false;
        if (isSaturated()) {
            return refuseSaturated();
        }
        synchronized (resolutionsLock) {
            f = resolutions.get(device.instance());
            if (f == null) {
                if (resolutions.size() >= limits.maxPendingResolutions()) {
                    stats.overloadRejections.increment();
                    diagnostics.emit(Kind.OVERLOAD, null, "too many devices being located");
                    return CompletableFuture.failedFuture(new BACnetOverloadException(
                            "more than " + limits.maxPendingResolutions() + " devices being located"));
                }
                f = new CompletableFuture<>();
                resolutions.put(device.instance(), f);
                fresh = true;
            }
        }
        if (fresh) {
            CompletableFuture<DiscoveredDevice> pending = f;
            try {
                broadcast(ServiceChoice.WHO_IS, DiscoveryCodec.encodeWhoIs(device.instance(), device.instance()));
                scheduler.schedule(() -> {
                    if (resolutions.remove(device.instance(), pending)) {
                        completeLater(pending, null, new BACnetDeviceNotFoundException(device));
                    }
                }, config.resolveTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (BACnetException e) {
                resolutions.remove(device.instance(), pending);
                completeLater(pending, null, e);
            } catch (RejectedExecutionException e) {
                resolutions.remove(device.instance(), pending);
                completeLater(pending, null, new BACnetClosedException("client closed"));
            }
        }
        return f;
    }

    @FunctionalInterface
    interface ResponseDecoder<T> {
        T decode(DiscoveredDevice binding, byte[] parameters) throws DecodeException, BACnetException;
    }

    /** Largest APDU to send to a device. */
    static int maxApdu(DiscoveredDevice d) {
        return Math.min(d.maxApduLength(), 1476);
    }

    /**
     * Parameter capacity of a confirmed request to a device: one APDU (4 header octets), or, when the device announces
     * that it receives segmented requests, {@code maxSegmentsAccepted} segments of 6 header octets each.
     */
    int capacity(DiscoveredDevice d) {
        if (d.segmentation().canReceive()) {
            return limits.maxSegmentsAccepted() * (maxApdu(d) - 6);
        }
        return maxApdu(d) - 4;
    }

    <T> CompletableFuture<T> request(DeviceIdentifier device, int service,
                                             Function<DiscoveredDevice, byte[]> encoder, ResponseDecoder<T> decoder) {
        return request(device, service, encoder, decoder, false);
    }

    /**
     * A confirmed request. When {@code sensitive} (the parameters carry a password), the encoded parameters and the
     * transaction manager's datagram are overwritten as soon as the transaction is finished.
     */
    <T> CompletableFuture<T> request(DeviceIdentifier device, int service,
                                             Function<DiscoveredDevice, byte[]> encoder, ResponseDecoder<T> decoder,
                                             boolean sensitive) {
        Objects.requireNonNull(device, "device");
        if (isSaturated()) {
            return refuseSaturated();
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        AtomicReference<CompletableFuture<?>> current = new AtomicReference<>();
        result.whenComplete((v, e) -> {
            CompletableFuture<?> c = current.get();
            if (result.isCancelled() && c != null) {
                c.cancel(false);
            }
        });
        CompletableFuture<DiscoveredDevice> resolution = resolveInternal(device).copy();
        current.set(resolution);
        resolution.whenComplete((binding, resolveError) -> {
            if (resolveError != null) {
                result.completeExceptionally(unwrap(resolveError));
                return;
            }
            if (result.isDone()) {
                return;
            }
            byte[] params;
            try {
                params = encoder.apply(binding);
            } catch (EncodeException e) {
                result.completeExceptionally(new BACnetProtocolException(binding.segmentation().canReceive()
                        ? "request does not fit in " + limits.maxSegmentsAccepted() + " segments of "
                                + maxApdu(binding) + " octets"
                        : "request does not fit in the device's maximum APDU of " + maxApdu(binding) + " octets"));
                return;
            } catch (RuntimeException e) {
                result.completeExceptionally(e); // thrown from here, it would leave the result pending for ever
                return;
            }
            stats.requests.increment();
            BACnetException refused = refusal();
            CompletableFuture<TransactionManager.Ack> tx = refused != null ? CompletableFuture.failedFuture(refused)
                    : node.submit(binding.address(), service, params, maxApdu(binding), binding.segmentation(),
                            sensitive, tsmEvents);
            if (sensitive) {
                // Also covers a submission refused before a transaction existed.
                tx.whenComplete((ack, e) -> java.util.Arrays.fill(params, (byte) 0));
            }
            current.set(tx);
            if (result.isCancelled()) {
                tx.cancel(false);
            }
            // The transaction manager completes on the receive or timer thread when the callback executor refuses it.
            dispatcher.whenDone(tx, (ack, txError) -> {
                if (txError != null) {
                    Throwable cause = unwrap(txError);
                    if (!(cause instanceof CancellationException) && !(cause instanceof BACnetTimeoutException)) {
                        stats.failures.increment();
                    }
                    result.completeExceptionally(cause);
                    return;
                }
                try {
                    T value = decoder.decode(binding, ack.parameters());
                    stats.successes.increment();
                    result.complete(value);
                } catch (DecodeException e) {
                    stats.failures.increment();
                    result.completeExceptionally(new BACnetProtocolException(node.reportedParameters(
                            Kind.MALFORMED_DATAGRAM, binding.address(), "malformed answer: " + e.getMessage(),
                            FrameRedaction.ServicePdu.COMPLEX_ACK, service, ack.parameters())));
                } catch (BACnetException | RuntimeException e) {
                    stats.failures.increment();
                    result.completeExceptionally(e);
                }
            });
        });
        return result;
    }

    static Throwable unwrap(Throwable t) {
        return t instanceof CompletionException && t.getCause() != null ? t.getCause() : t;
    }

    static <T> ResponseDecoder<T> simpleAck(T value) {
        return (binding, params) -> {
            if (params != null) {
                throw new BACnetProtocolException("ComplexACK where a SimpleACK was expected");
            }
            return value;
        };
    }

    /** A decoder of a ComplexACK: a SimpleACK in its place is a protocol error. */
    static <T> ResponseDecoder<T> complexAck(String service, ResponseDecoder<T> decoder) {
        return (d, params) -> {
            if (params == null) {
                throw new BACnetProtocolException("SimpleACK to " + service);
            }
            return decoder.decode(d, params);
        };
    }

    static final long UNSIGNED32_MAX = 0xFFFF_FFFFL;

    static void checkRange(long value, long min, long max, String what) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(what + " out of range " + min + ".." + max + ": " + value);
        }
    }

    <T> void completeLater(CompletableFuture<T> f, T value, Throwable error) {
        dispatcher.completion(error == null ? () -> f.complete(value) : () -> f.completeExceptionally(error));
    }

    boolean isSaturated() {
        return dispatcher.saturated();
    }

    /** A new operation while too many callbacks are waiting: failed at once, so that the caller owns it. */
    <T> CompletableFuture<T> refuseSaturated() {
        stats.overloadRejections.increment();
        return CompletableFuture.failedFuture(dispatcher.refusal());
    }
}
