package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.Diagnostics;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Value monitors: each Flow subscriber watches one property, through a COV subscription of {@link CovManager} or by
 * polling when the device does not accept one. With COV the value is also read once per subscription lifetime,
 * because neither a silent loss of the subscription nor a dropped notification shows otherwise.
 *
 * <p>A monitor has at most one read running and schedules the next one when it completes. No deadline guards this:
 * every request ends, and its completion is never dropped. Scheduler tasks only start requests.
 */
final class ValueMonitors {

    private final PropertyServices properties;
    private final CovManager cov;
    private final RequestEngine engine;
    private final ClientLimits limits;
    private final CallbackDispatcher dispatcher;
    private final ScheduledExecutorService scheduler;
    private final Diagnostics diagnostics;
    private final Stats stats;
    private final Object registry = new Object();
    /** Guarded by registry. */
    private final Set<Monitor> monitors = new HashSet<>();
    private boolean closed;

    ValueMonitors(PropertyServices properties, CovManager cov, RequestEngine engine, ClientLimits limits,
                  CallbackDispatcher dispatcher, ScheduledExecutorService scheduler, Diagnostics diagnostics,
                  Stats stats) {
        this.properties = properties;
        this.cov = cov;
        this.engine = engine;
        this.limits = limits;
        this.dispatcher = dispatcher;
        this.scheduler = scheduler;
        this.diagnostics = diagnostics;
        this.stats = stats;
    }

    Flow.Publisher<ValueUpdate> publisher(DeviceIdentifier device, ObjectIdentifier object,
                                          PropertyReference property, MonitorOptions options) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(options, "options");
        PropertyIdentifier id = property.property();
        if (PropertyIdentifier.ALL.equals(id) || PropertyIdentifier.REQUIRED.equals(id)
                || PropertyIdentifier.OPTIONAL.equals(id)) {
            throw new IllegalArgumentException("a monitor takes one named property, not " + id.name());
        }
        CovOptions subscription = subscription(property, options.cov());
        return subscriber -> subscribe(Objects.requireNonNull(subscriber, "subscriber"),
                new Monitor(device, object, property, options, subscription));
    }

    /** SubscribeCOV for Present_Value without increment, else SubscribeCOVProperty. */
    private static CovOptions subscription(PropertyReference property, CovOptions wanted) {
        if (wanted.property().isPresent() && !wanted.property().get().equals(property)) {
            throw new IllegalArgumentException("the property of the COV options is not the monitored property");
        }
        CovOptions options = CovOptions.defaults().confirmed(wanted.isConfirmed()).lifetime(wanted.lifetime());
        if (property.equals(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE))
                && wanted.covIncrement().isEmpty()) {
            return options;
        }
        options = options.property(property);
        return wanted.covIncrement().isPresent() ? options.covIncrement(wanted.covIncrement().get()) : options;
    }

    private final class Monitor {
        final DeviceIdentifier device;
        final ObjectIdentifier object;
        final PropertyReference property;
        final MonitorOptions options;
        final CovOptions subscription;
        BoundedSubscription<ValueUpdate> flow;
        private final Object lock = new Object();
        // Guarded by lock.
        boolean polling;
        boolean stopped;
        boolean reading;
        boolean readAgain;
        /** Changes when a running read becomes obsolete: a notification arrived, or the client disconnected. */
        long generation;
        CompletableFuture<BACnetValue> read;
        ScheduledFuture<?> timer;
        Flow.Subscription notifications;
        /** The last value or failure class given to the subscriber. */
        Object last;

        Monitor(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property, MonitorOptions options,
                CovOptions subscription) {
            this.device = device;
            this.object = object;
            this.property = property;
            this.options = options;
            this.subscription = subscription;
            this.polling = options.isPollOnly();
        }

        private Duration interval() {
            return polling ? options.pollInterval() : subscription.lifetime();
        }

        void forget() {
            synchronized (lock) {
                last = null;
            }
        }

        /** Gives the subscriber a value or a failure, when it differs from the last one. Holds the lock. */
        private void emit(ValueUpdate.Source source, BACnetValue value, BACnetException failure) {
            Object state = failure == null ? value : failure.getClass();
            if (!state.equals(last)) {
                last = state; // before the offer, which can drop the item and forget it again
                flow.offer(new ValueUpdate(device, object, property, Optional.ofNullable(value),
                        Optional.ofNullable(failure), source, Instant.now()));
            }
        }

        /** Holds the lock. */
        private void schedule(Duration delay) {
            if (timer != null) {
                timer.cancel(false);
            }
            try {
                timer = scheduler.schedule(this::poll, delay.toMillis(), TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                // Scheduler stopped: the client is closing.
            }
        }

        void poll() {
            long started;
            synchronized (lock) {
                if (stopped) {
                    return;
                }
                if (reading) {
                    readAgain = true;
                    return;
                }
                reading = true;
                started = generation;
                if (timer != null) {
                    timer.cancel(false);
                }
            }
            CompletableFuture<BACnetValue> request =
                    properties.readProperty(device, object, property).toCompletableFuture();
            synchronized (lock) {
                read = request;
                if (stopped) {
                    request.cancel(false);
                }
            }
            request.whenComplete((value, error) -> polled(started, value, error));
        }

        private void polled(long started, BACnetValue value, Throwable error) {
            synchronized (lock) {
                completed(started, value, error);
            }
        }

        /** Holds the lock. */
        private void completed(long started, BACnetValue value, Throwable error) {
            reading = false;
            read = null;
            if (stopped) {
                return;
            }
            if (generation == started) {
                Throwable cause = error == null ? null : RequestEngine.unwrap(error);
                if (cause == null) {
                    emit(ValueUpdate.Source.POLL, value, null);
                } else if (cause instanceof BACnetException failure) {
                    emit(ValueUpdate.Source.POLL, null, failure);
                } else if (!(cause instanceof CancellationException)) {
                    emit(ValueUpdate.Source.POLL, null,
                            new BACnetProtocolException("read failed: " + cause.getClass().getSimpleName()));
                }
            }
            schedule(readAgain ? Duration.ZERO : interval());
            readAgain = false;
        }

        void stop() {
            CompletableFuture<BACnetValue> running;
            Flow.Subscription subscribed;
            synchronized (lock) {
                if (stopped) {
                    return;
                }
                stopped = true;
                if (timer != null) {
                    timer.cancel(false);
                }
                running = read;
                subscribed = notifications;
            }
            synchronized (registry) {
                monitors.remove(this);
            }
            if (running != null) {
                running.cancel(false);
            }
            if (subscribed != null) {
                subscribed.cancel();
            }
        }

        /** Receives the COV notifications of this monitor. */
        private final class Notifications implements Flow.Subscriber<CovNotification> {
            @Override
            public void onSubscribe(Flow.Subscription s) {
                boolean late;
                synchronized (lock) {
                    late = stopped;
                    notifications = s;
                }
                if (late) {
                    s.cancel();
                } else {
                    s.request(Long.MAX_VALUE);
                }
            }

            @Override
            public void onNext(CovNotification n) {
                for (PropertyValue v : n.values()) {
                    if (v.reference().equals(property)) {
                        synchronized (lock) {
                            if (!stopped) {
                                generation++;
                                emit(ValueUpdate.Source.COV, v.value(), null);
                            }
                        }
                        return;
                    }
                }
            }

            @Override
            public void onError(Throwable t) {
                if (t instanceof BACnetClosedException || t instanceof BACnetDeviceNotFoundException) {
                    flow.error(t);
                    stop();
                    return;
                }
                synchronized (lock) {
                    if (stopped) {
                        return;
                    }
                    polling = true;
                    if (!reading) {
                        schedule(options.pollInterval());
                    }
                }
                diagnostics.emit(Kind.COV_SUBSCRIPTION, null, "monitor of " + object + " on " + device
                        + " polls: subscription failed (" + t.getClass().getSimpleName() + ")");
            }

            @Override
            public void onComplete() {
                // The client is closing: closeAll() ends the monitor.
            }
        }
    }

    private void subscribe(Flow.Subscriber<? super ValueUpdate> subscriber, Monitor m) {
        m.flow = new BoundedSubscription<>(subscriber, dispatcher, limits.notificationBufferSize(),
                limits.overflowPolicy(), m::stop, new BoundedSubscription.Hooks() {
                    @Override
                    public void dropped() {
                        stats.covNotificationsDropped.increment();
                    }

                    @Override
                    public void subscriberFailed() {
                        diagnostics.callbackFailed("a Flow subscriber");
                    }

                    @Override
                    public void overloaded(int count) {
                        stats.overloadRejections.add(count);
                        m.forget(); // the next read gives the value again
                    }
                });
        BACnetException refusal = null;
        boolean saturated = engine.isSaturated();
        synchronized (registry) {
            if (closed) {
                refusal = new BACnetClosedException("client closed");
            } else if (saturated) {
                refusal = dispatcher.refusal();
            } else if (monitors.size() >= limits.maxMonitors()) {
                refusal = new BACnetOverloadException("more than " + limits.maxMonitors() + " monitors");
            } else {
                monitors.add(m);
            }
        }
        m.flow.start();
        if (refusal != null) {
            if (refusal instanceof BACnetOverloadException) {
                stats.overloadRejections.increment();
                diagnostics.emit(Kind.OVERLOAD, null, refusal.getMessage());
            }
            m.flow.error(refusal);
            return;
        }
        if (!m.options.isPollOnly()) {
            cov.publisher(m.device, m.object, m.subscription).subscribe(m.new Notifications());
        }
        m.poll(); // the first value, without waiting for a notification
    }

    private List<Monitor> all() {
        synchronized (registry) {
            return new ArrayList<>(monitors);
        }
    }

    /** Reads every value again (after connect). */
    void onConnected() {
        all().forEach(Monitor::poll);
    }

    /** Tells every subscriber at once (after disconnect); the reads continue and resume with the next connect. */
    void onDisconnected() {
        BACnetClosedException reason = new BACnetClosedException("client disconnected");
        for (Monitor m : all()) {
            synchronized (m.lock) {
                if (!m.stopped) {
                    m.generation++;
                    m.emit(ValueUpdate.Source.POLL, null, reason);
                }
            }
        }
    }

    /** Completes every subscriber; no monitor starts afterwards. */
    void closeAll() {
        synchronized (registry) {
            closed = true;
        }
        for (Monitor m : all()) {
            m.flow.complete();
            m.stop();
        }
    }
}
