package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.RouterAnnouncement;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.client.ObjectLocation;
import com.monindo.protocol.bacnet.codec.EncodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.support.Diagnostics;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Who-Is and Who-Has windows, and the I-Am and I-Have received.
 */
final class DiscoveryServices {

    /** Bounds of one router discovery. */
    static final int MAX_ROUTERS = 64;
    static final int MAX_NETWORKS_PER_ROUTER = 1024;

    private final RequestEngine engine;
    private final ClientLimits limits;
    private final ScheduledExecutorService scheduler;
    private final Stats stats;
    private final Diagnostics diagnostics;
    private final DeviceCache cache;
    private final HotPublisher<DiscoveredDevice> discovered;
    private final Set<Collector<DiscoveredDevice>> deviceCollectors = ConcurrentHashMap.newKeySet();
    private final Set<Collector<ObjectLocation>> haveCollectors = ConcurrentHashMap.newKeySet();
    private final Set<Collector<RouterAnnouncement>> routerCollectors = ConcurrentHashMap.newKeySet();
    private final Set<Collector<NetworkNumber>> numberCollectors = ConcurrentHashMap.newKeySet();

    DiscoveryServices(RequestEngine engine, ClientLimits limits, ScheduledExecutorService scheduler, Stats stats,
                      Diagnostics diagnostics, DeviceCache cache, HotPublisher<DiscoveredDevice> discovered) {
        this.engine = engine;
        this.limits = limits;
        this.scheduler = scheduler;
        this.stats = stats;
        this.diagnostics = diagnostics;
        this.cache = cache;
        this.discovered = discovered;
    }

    HotPublisher<DiscoveredDevice> publisher() {
        return discovered;
    }

    /** Fails every running discovery. */
    void failAll(BACnetException reason) {
        for (Collector<DiscoveredDevice> c : deviceCollectors) {
            c.fail(reason);
        }
        for (Collector<ObjectLocation> c : haveCollectors) {
            c.fail(reason);
        }
        for (Collector<RouterAnnouncement> c : routerCollectors) {
            c.fail(reason);
        }
        for (Collector<NetworkNumber> c : numberCollectors) {
            c.fail(reason);
        }
    }

    CompletionStage<List<DiscoveredDevice>> discover(Duration window) {
        return discoverRange(-1, -1, window);
    }

    CompletionStage<List<DiscoveredDevice>> discover(int lowInstance, int highInstance, Duration window) {
        DeviceIdentifier.of(lowInstance);
        DeviceIdentifier.of(highInstance);
        if (lowInstance > highInstance) {
            throw new IllegalArgumentException("low instance above high instance");
        }
        return discoverRange(lowInstance, highInstance, window);
    }

    private CompletionStage<List<DiscoveredDevice>> discoverRange(int low, int high, Duration window) {
        checkWindow(window);
        Predicate<DiscoveredDevice> filter = low < 0 ? d -> true
                : d -> d.device().instance() >= low && d.device().instance() <= high;
        Collector<DiscoveredDevice> c = new Collector<>(filter, d -> d.device().instance(), deviceCollectors);
        return collect(c, deviceCollectors, window,
                () -> engine.broadcast(ServiceChoice.WHO_IS, DiscoveryCodec.encodeWhoIs(low, high)));
    }

    CompletionStage<List<DiscoveredDevice>> discoverNetwork(int network, Duration window) {
        if (network < 1 || network > 0xFFFE) {
            throw new IllegalArgumentException("network number out of range 1..65534: " + network);
        }
        checkWindow(window);
        Collector<DiscoveredDevice> c = new Collector<>(d -> d.address().network() == network,
                d -> d.device().instance(), deviceCollectors);
        return collect(c, deviceCollectors, window,
                () -> engine.broadcast(network, ServiceChoice.WHO_IS, DiscoveryCodec.encodeWhoIs(-1, -1)));
    }

    CompletionStage<List<RouterAnnouncement>> discoverRouters(Duration window) {
        checkWindow(window);
        Collector<RouterAnnouncement> c = new Collector<>(a -> true, RouterAnnouncement::router, routerCollectors,
                MAX_ROUTERS, DiscoveryServices::union);
        return collect(c, routerCollectors, window, () -> engine.networkMessage(Npdu.WHO_IS_ROUTER_TO_NETWORK));
    }

    CompletionStage<Optional<NetworkNumber>> discoverNetworkNumber(Duration window) {
        checkWindow(window);
        // One result: the first report, or a later one from a configured source.
        Collector<NetworkNumber> c = new Collector<>(n -> true, n -> 0, numberCollectors, 1,
                (kept, next) -> kept.configured() || !next.configured() ? kept : next);
        return collect(c, numberCollectors, window, () -> engine.networkMessage(Npdu.WHAT_IS_NETWORK_NUMBER))
                .thenApply(found -> found.stream().findFirst());
    }

    /** A router may list its networks in several messages. */
    private static RouterAnnouncement union(RouterAnnouncement kept, RouterAnnouncement next) {
        return new RouterAnnouncement(kept.router(), Stream.concat(kept.networks().stream(), next.networks().stream())
                .distinct().limit(MAX_NETWORKS_PER_ROUTER).toList());
    }

    CompletionStage<List<ObjectLocation>> whoHas(ObjectIdentifier object, Duration window) {
        Objects.requireNonNull(object, "object");
        checkWindow(window);
        Collector<ObjectLocation> c = new Collector<>(l -> l.object().equals(object),
                l -> l.device().instance(), haveCollectors);
        return collect(c, haveCollectors, window,
                () -> engine.broadcast(ServiceChoice.WHO_HAS, DiscoveryCodec.encodeWhoHas(object, null, 1476)));
    }

    CompletionStage<List<ObjectLocation>> whoHas(String objectName, Duration window) {
        Objects.requireNonNull(objectName, "objectName");
        checkWindow(window);
        BACnetValue.CharacterString name = BACnetValue.CharacterString.of(objectName);
        byte[] params;
        try {
            params = DiscoveryCodec.encodeWhoHas(null, name, 1400);
        } catch (EncodeException e) {
            throw new IllegalArgumentException("object name too long", e);
        }
        Collector<ObjectLocation> c = new Collector<>(l -> objectName.equals(l.objectName()),
                l -> l.device().instance() + "/" + l.object(), haveCollectors);
        return collect(c, haveCollectors, window, () -> engine.broadcast(ServiceChoice.WHO_HAS, params));
    }

    private static void checkWindow(Duration window) {
        Objects.requireNonNull(window, "window");
        if (window.compareTo(Duration.ofMillis(10)) < 0 || window.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("window must be between 10 ms and 10 min");
        }
    }

    private <T> CompletionStage<List<T>> collect(Collector<T> c, Set<Collector<T>> set, Duration window,
                                                 BroadcastAction send) {
        if (!engine.isConnected()) {
            return CompletableFuture.failedFuture(new BACnetClosedException("client not connected"));
        }
        if (engine.isSaturated()) {
            return engine.refuseSaturated();
        }
        synchronized (set) {
            if (deviceCollectors.size() + haveCollectors.size() + routerCollectors.size() + numberCollectors.size()
                    >= limits.maxConcurrentDiscoveries()) {
                stats.overloadRejections.increment();
                diagnostics.emit(Kind.OVERLOAD, null, "too many discoveries at once");
                return CompletableFuture.failedFuture(new BACnetOverloadException(
                        "more than " + limits.maxConcurrentDiscoveries() + " discoveries at once"));
            }
            set.add(c);
        }
        try {
            send.run();
        } catch (BACnetException e) {
            set.remove(c);
            return CompletableFuture.failedFuture(e);
        }
        try {
            scheduler.schedule(c::finish, window.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            c.fail(new BACnetClosedException("client closed"));
        }
        return c.future;
    }

    @FunctionalInterface
    private interface BroadcastAction {
        void run() throws BACnetException;
    }

    /** Results gathered during a discovery window, deduplicated and bounded. */
    private final class Collector<T> {
        final Predicate<T> filter;
        final Function<T, Object> key;
        final Set<Collector<T>> owner;
        final int capacity;
        final BinaryOperator<T> merge;
        final Map<Object, T> items = new LinkedHashMap<>();
        final CompletableFuture<List<T>> future = new CompletableFuture<>();

        Collector(Predicate<T> filter, Function<T, Object> key, Set<Collector<T>> owner) {
            this(filter, key, owner, limits.maxDeviceCacheEntries(), (kept, next) -> next);
        }

        Collector(Predicate<T> filter, Function<T, Object> key, Set<Collector<T>> owner, int capacity,
                  BinaryOperator<T> merge) {
            this.capacity = capacity;
            this.merge = merge;
            this.filter = filter;
            this.key = key;
            this.owner = owner;
            future.whenComplete((v, e) -> owner.remove(this));
        }

        synchronized void offer(T item) {
            if (!future.isDone() && filter.test(item)) {
                Object k = key.apply(item);
                if (items.containsKey(k) || items.size() < capacity) {
                    items.merge(k, item, merge);
                }
            }
        }

        void finish() {
            List<T> result;
            synchronized (this) {
                result = List.copyOf(items.values());
            }
            owner.remove(this);
            engine.completeLater(future, result, null);
        }

        void fail(BACnetException e) {
            owner.remove(this);
            engine.completeLater(future, null, e);
        }
    }

    void onIAm(BACnetAddress source, DiscoveryCodec.IAm iam) {
        DiscoveredDevice d = new DiscoveredDevice(DeviceIdentifier.of(iam.device().instance()), source,
                (int) iam.maxApduLength(), Segmentation.fromValue(iam.segmentation()), (int) iam.vendorId(),
                Instant.now());
        stats.devicesDiscovered.increment();
        DeviceCache.Update update = cache.onIAm(d);
        switch (update.outcome()) {
            case ADDRESS_CHANGED -> diagnostics.emit(Kind.DEVICE_ADDRESS_CHANGED, source,
                    d.device() + " moved from " + update.previous().address());
            case STATIC_CONTRADICTED -> diagnostics.emit(Kind.STATIC_BINDING_CONTRADICTED, source,
                    d.device() + " is registered at " + update.previous().address());
            case FULL -> diagnostics.emit(Kind.OVERLOAD, source, "device cache full");
            default -> {
                // NEW, REFRESHED, STATIC_CONFIRMED
            }
        }
        for (Collector<DiscoveredDevice> c : deviceCollectors) {
            c.offer(d);
        }
        engine.located(d.device().instance(), update.outcome() == DeviceCache.Outcome.STATIC_CONTRADICTED
                || update.outcome() == DeviceCache.Outcome.STATIC_CONFIRMED ? update.previous() : d);
        discovered.publish(d);
    }

    void onRouter(BACnetAddress router, List<Integer> networks) {
        if (routerCollectors.isEmpty()) {
            return;
        }
        RouterAnnouncement announcement = new RouterAnnouncement(router,
                networks.stream().distinct().limit(MAX_NETWORKS_PER_ROUTER).toList());
        for (Collector<RouterAnnouncement> c : routerCollectors) {
            c.offer(announcement);
        }
    }

    void onNetworkNumber(NetworkNumber number) {
        for (Collector<NetworkNumber> c : numberCollectors) {
            c.offer(number);
        }
    }

    void onIHave(BACnetAddress source, DiscoveryCodec.IHave ihave) {
        ObjectLocation location = new ObjectLocation(DeviceIdentifier.of(ihave.device().instance()), ihave.object(),
                ihave.name().text(), source);
        for (Collector<ObjectLocation> c : haveCollectors) {
            c.offer(location);
        }
    }
}
