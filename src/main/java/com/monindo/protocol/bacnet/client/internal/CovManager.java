package com.monindo.protocol.bacnet.client.internal;

import java.util.Optional;
import java.util.List;
import com.monindo.protocol.bacnet.type.SubscribeCOVPropertyMultipleRequest;
import com.monindo.protocol.bacnet.type.COVSubscriptionSpecification;
import com.monindo.protocol.bacnet.type.COVNotificationValue;
import com.monindo.protocol.bacnet.type.COVNotificationMultipleRequest;
import com.monindo.protocol.bacnet.type.COVNotification;
import com.monindo.protocol.bacnet.apdu.ServiceCodec;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.support.Diagnostics;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Flow;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * COV subscriptions: one BACnet subscription per Flow subscriber, renewed at 80 % of its lifetime,
 * re-established after a reconnect, cancelled with the Flow subscription. A notification is delivered only when its
 * process identifier, initiating device and monitored object match a subscription of this client and it comes from
 * the address the subscription was made with.
 */
final class CovManager {

    /** Sends a subscription request and gives the binding it used. */
    interface Requester {
        CompletableFuture<DiscoveredDevice> confirmed(DeviceIdentifier device, int serviceChoice,
                                                      java.util.function.Function<DiscoveredDevice, byte[]> encoder);

        boolean isConnected();

        java.util.Optional<DiscoveredDevice> binding(DeviceIdentifier device);
    }

    final class Sub {
        final long processId;
        final DeviceIdentifier device;
        /** The monitored object, {@code null} for a subscription to several properties. */
        final ObjectIdentifier object;
        /** What SubscribeCOVPropertyMultiple monitors, {@code null} for the other subscriptions. */
        final List<COVSubscriptionSpecification> specifications;
        final CovOptions options;
        BoundedSubscription<CovNotification> flow;
        volatile BACnetAddress address;
        volatile ScheduledFuture<?> renewal;
        volatile boolean established;
        volatile boolean cancelled;

        Sub(long processId, DeviceIdentifier device, ObjectIdentifier object,
            List<COVSubscriptionSpecification> specifications, CovOptions options) {
            this.processId = processId;
            this.device = device;
            this.object = object;
            this.specifications = specifications;
            this.options = options;
        }

        String what() {
            return object != null ? object.toString() : specifications.size() + " monitored objects";
        }

        byte[] encode(boolean cancel) {
            if (specifications != null) {
                // A cancellation is the request without lifetime and without notification type.
                return ServiceCodec.encode(SubscribeCOVPropertyMultipleRequest.TYPE,
                        new SubscribeCOVPropertyMultipleRequest(processId,
                                cancel ? Optional.empty() : Optional.of(options.isConfirmed()),
                                cancel ? Optional.empty() : Optional.of(options.lifetime().toSeconds()),
                                Optional.empty(), specifications), 1470);
            }
            long lifetime = cancel ? -1 : options.lifetime().toSeconds();
            if (options.property().isPresent()) {
                return CovCodec.encodeSubscribeCovProperty(processId, object, options.isConfirmed(), lifetime,
                        options.property().get(), options.covIncrement().orElse(null));
            }
            return CovCodec.encodeSubscribeCov(processId, object, options.isConfirmed(), lifetime);
        }

        int service() {
            if (specifications != null) {
                return ServiceChoice.SUBSCRIBE_COV_PROPERTY_MULTIPLE;
            }
            return options.property().isPresent() ? ServiceChoice.SUBSCRIBE_COV_PROPERTY : ServiceChoice.SUBSCRIBE_COV;
        }
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Map<Long, Sub> subs = new ConcurrentHashMap<>();
    private final Requester requester;
    private final ClientLimits limits;
    private final CallbackDispatcher dispatcher;
    private final ScheduledExecutorService scheduler;
    private final Diagnostics diagnostics;
    private final Stats stats;
    private final BoundedSubscription.Hooks hooks;
    private final AtomicLong nextProcessId;

    CovManager(Requester requester, ClientLimits limits, CallbackDispatcher dispatcher, ScheduledExecutorService scheduler,
               Diagnostics diagnostics, Stats stats, BoundedSubscription.Hooks hooks) {
        this.requester = requester;
        this.limits = limits;
        this.dispatcher = dispatcher;
        this.scheduler = scheduler;
        this.diagnostics = diagnostics;
        this.stats = stats;
        this.hooks = hooks;
        // Unpredictable start: a third party cannot guess identifiers to inject notifications.
        this.nextProcessId = new AtomicLong(1 + RANDOM.nextInt(Integer.MAX_VALUE));
    }

    Flow.Publisher<CovNotification> publisher(DeviceIdentifier device, ObjectIdentifier object, CovOptions options) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(options, "options");
        return subscriber -> subscribe(Objects.requireNonNull(subscriber, "subscriber"), device, object, null,
                options);
    }

    Flow.Publisher<CovNotification> publisher(DeviceIdentifier device,
                                              List<COVSubscriptionSpecification> specifications, CovOptions options) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(options, "options");
        List<COVSubscriptionSpecification> specs = List.copyOf(specifications);
        if (specs.isEmpty()) {
            throw new IllegalArgumentException("at least one specification");
        }
        return subscriber -> subscribe(Objects.requireNonNull(subscriber, "subscriber"), device, null, specs, options);
    }

    private long nextProcessId() {
        return nextProcessId.getAndUpdate(v -> v >= 0xFFFF_FFFFL ? 1 : v + 1);
    }

    private void subscribe(Flow.Subscriber<? super CovNotification> subscriber, DeviceIdentifier device,
                           ObjectIdentifier object, List<COVSubscriptionSpecification> specifications,
                           CovOptions options) {
        Sub s = new Sub(nextProcessId(), device, object, specifications, options);
        s.flow = new BoundedSubscription<>(subscriber, dispatcher, limits.notificationBufferSize(),
                limits.overflowPolicy(), () -> cancel(s), hooks);
        String refusal = null;
        synchronized (this) {
            if (subs.size() >= limits.maxCovSubscriptions()) {
                refusal = "more than " + limits.maxCovSubscriptions() + " COV subscriptions";
            } else if (countFor(device) >= limits.maxCovSubscriptionsPerDevice()) {
                refusal = "more than " + limits.maxCovSubscriptionsPerDevice() + " COV subscriptions for " + device;
            } else {
                subs.put(s.processId, s);
            }
        }
        s.flow.start();
        if (refusal != null) {
            stats.overloadRejections.increment();
            diagnostics.emit(Kind.OVERLOAD, null, refusal);
            s.flow.error(new BACnetOverloadException(refusal));
            return;
        }
        establish(s, true);
    }

    private int countFor(DeviceIdentifier device) {
        int n = 0;
        for (Sub s : subs.values()) {
            if (s.device.equals(device)) {
                n++;
            }
        }
        return n;
    }

    private void establish(Sub s, boolean initial) {
        if (s.cancelled) {
            return;
        }
        requester.confirmed(s.device, s.service(), dd -> s.encode(false)).whenComplete((dd, error) -> {
            if (s.cancelled) {
                if (error == null) {
                    sendCancel(s);
                }
                return;
            }
            if (error == null) {
                s.address = dd.address();
                s.established = true;
                long renewMillis = s.options.lifetime().toMillis() * 8 / 10;
                schedule(s, Duration.ofMillis(renewMillis));
                diagnostics.emit(Kind.COV_SUBSCRIPTION, dd.address(),
                        (initial ? "subscribed " : "renewed ") + s.what() + " on " + s.device);
            } else if (initial) {
                subs.remove(s.processId);
                diagnostics.emit(Kind.COV_SUBSCRIPTION, null, "subscription to " + s.what() + " on " + s.device
                        + " failed: " + unwrap(error).getMessage());
                s.flow.error(unwrap(error));
            } else {
                Duration retry = Duration.ofMillis(Math.max(1_000,
                        Math.min(30_000, s.options.lifetime().toMillis() / 10)));
                diagnostics.emit(Kind.COV_SUBSCRIPTION, s.address, "renewal of " + s.what() + " on " + s.device
                        + " failed (" + unwrap(error).getClass().getSimpleName() + "), retry in " + retry);
                schedule(s, retry);
            }
        });
    }

    private static Throwable unwrap(Throwable t) {
        return t instanceof CompletionException && t.getCause() != null ? t.getCause() : t;
    }

    /**
     * Arms the one renewal timer of {@code s}. It replaces the armed one: a renewal that was in flight at a disconnect
     * can fail after the next connect has armed its own, and two timers would then renew for ever.
     */
    private void schedule(Sub s, Duration delay) {
        synchronized (s) {
            if (s.cancelled) {
                return;
            }
            ScheduledFuture<?> previous = s.renewal;
            if (previous != null) {
                previous.cancel(false);
            }
            try {
                s.renewal = scheduler.schedule(() -> establish(s, false), delay.toMillis(), TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                // Scheduler stopped: the client is closing.
            }
        }
    }

    private void cancel(Sub s) {
        synchronized (s) {
            if (s.cancelled) {
                return;
            }
            s.cancelled = true;
        }
        subs.remove(s.processId);
        ScheduledFuture<?> r = s.renewal;
        if (r != null) {
            r.cancel(false);
        }
        if (s.established) {
            sendCancel(s);
            diagnostics.emit(Kind.COV_SUBSCRIPTION, s.address, "cancelled " + s.what() + " on " + s.device);
        }
    }

    /** Best effort: the cancellation's answer is not awaited. */
    private void sendCancel(Sub s) {
        if (requester.isConnected()) {
            requester.confirmed(s.device, s.service(), dd -> s.encode(true));
        }
    }

    /** Delivers a notification; {@code false} when it matches no subscription (it is then dropped and reported). */
    boolean onNotification(BACnetAddress source, CovCodec.CovNotificationData n, boolean confirmed) {
        Sub s = subs.get(n.subscriberProcessId());
        String problem = null;
        if (s == null || s.cancelled) {
            problem = "no subscription with process identifier " + n.subscriberProcessId();
        } else if (s.device.instance() != n.initiatingDevice().instance() || s.object == null
                || !s.object.equals(n.monitoredObject())) {
            problem = "device or object does not match the subscription";
        } else if (!fromSubscribedDevice(s, source)) {
            problem = "notification from an address other than the subscribed device's";
        }
        if (problem != null) {
            stats.covNotificationsDropped.increment();
            diagnostics.emit(Kind.UNEXPECTED_COV_NOTIFICATION, source, problem);
            return false;
        }
        stats.covNotifications.increment();
        s.flow.offer(new CovNotification(s.device, s.object, Duration.ofSeconds(n.timeRemaining()), n.values(),
                confirmed));
        return true;
    }

    private boolean fromSubscribedDevice(Sub s, BACnetAddress source) {
        BACnetAddress expected = s.address != null ? s.address
                : requester.binding(s.device).map(DiscoveredDevice::address).orElse(null);
        return expected != null && expected.equals(source);
    }

    /** A COVNotificationMultiple: one notification per monitored object of the subscription. */
    boolean onNotification(BACnetAddress source, COVNotificationMultipleRequest n, boolean confirmed) {
        Sub s = subs.get(n.subscriberProcessIdentifier());
        boolean delivered = false;
        if (s != null && !s.cancelled && s.specifications != null
                && s.device.instance() == n.initiatingDeviceIdentifier().instance()
                && fromSubscribedDevice(s, source)) {
            for (COVNotification object : n.listOfCovNotifications()) {
                ObjectIdentifier id = object.monitoredObjectIdentifier();
                if (s.specifications.stream().noneMatch(m -> m.monitoredObjectIdentifier().equals(id))) {
                    continue;
                }
                List<PropertyValue> values = new ArrayList<>(object.listOfValues().size());
                for (COVNotificationValue v : object.listOfValues()) {
                    PropertyReference reference = v.propertyArrayIndex().isPresent()
                            ? PropertyReference.of(v.propertyIdentifier(), v.propertyArrayIndex().get())
                            : PropertyReference.of(v.propertyIdentifier());
                    values.add(PropertyValue.of(reference, v.value()));
                }
                stats.covNotifications.increment();
                s.flow.offer(new CovNotification(s.device, id, Duration.ofSeconds(n.timeRemaining()), values,
                        confirmed));
                delivered = true;
            }
        }
        if (!delivered) {
            stats.covNotificationsDropped.increment();
            diagnostics.emit(Kind.UNEXPECTED_COV_NOTIFICATION, source, "multiple notification matches no subscription");
        }
        return delivered;
    }

    /** Re-establishes every subscription (after connect). */
    void onConnected() {
        for (Sub s : new ArrayList<>(subs.values())) {
            ScheduledFuture<?> r = s.renewal;
            if (r != null) {
                r.cancel(false);
            }
            establish(s, false);
        }
    }

    /** Stops renewals (after disconnect); subscriptions are kept for the next connect. */
    void onDisconnected() {
        for (Sub s : subs.values()) {
            ScheduledFuture<?> r = s.renewal;
            if (r != null) {
                r.cancel(false);
            }
            s.established = false;
        }
    }

    /** Cancels every subscription (best effort on the network) and completes the Flow subscribers. */
    void closeAll() {
        for (Sub s : new ArrayList<>(subs.values())) {
            synchronized (s) {
                s.cancelled = true;
            }
            ScheduledFuture<?> r = s.renewal;
            if (r != null) {
                r.cancel(false);
            }
            if (s.established) {
                sendCancel(s);
            }
            s.flow.complete();
        }
        subs.clear();
    }

    int active() {
        return subs.size();
    }
}
