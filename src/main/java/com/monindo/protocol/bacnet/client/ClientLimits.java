package com.monindo.protocol.bacnet.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/**
 * Every resource bound of a client. Defaults suit a
 * SCADA poller on one BACnet/IP network. Immutable; use
 * {@link #builder()}.
 */
public final class ClientLimits {

    private static final Set<Integer> APDU_SIZES = Set.of(50, 128, 206, 480, 1024, 1476);
    private static final Set<Integer> SEGMENT_COUNTS = Set.of(2, 4, 8, 16, 32, 64);

    private final int maxApduLengthAccepted;
    private final int maxSegmentsAccepted;
    private final int windowSize;
    private final int maxInFlightPerDevice;
    private final int maxQueuedPerDevice;
    private final int maxInFlightTotal;
    private final int maxQueuedTotal;
    private final int maxNestingDepth;
    private final int maxDecodedValues;
    private final int maxDeviceCacheEntries;
    private final int maxIAmPerSecond;
    private final int maxEventNotificationsPerSecond;
    private final int maxCovSubscriptions;
    private final int maxCovSubscriptionsPerDevice;
    private final int notificationBufferSize;
    private final OverflowPolicy overflowPolicy;
    private final int maxConcurrentDiscoveries;
    private final int maxPendingResolutions;
    private final int maxPublisherSubscribers;
    private final int breakerThreshold;
    private final Duration breakerOpenDuration;
    private final int maxDiagnosticEventsPerSecond;

    private final int maxObjectListSize;
    private final int maxBatchReferences;
    private final int propertiesPerRequest;
    private final int maxConcurrentBatchChunks;
    private final int maxConcurrentHelperOperations;
    private final int maxMonitors;

    private ClientLimits(Builder b) {
        this.maxApduLengthAccepted = b.maxApduLengthAccepted;
        this.maxSegmentsAccepted = b.maxSegmentsAccepted;
        this.windowSize = b.windowSize;
        this.maxInFlightPerDevice = b.maxInFlightPerDevice;
        this.maxQueuedPerDevice = b.maxQueuedPerDevice;
        this.maxInFlightTotal = b.maxInFlightTotal;
        this.maxQueuedTotal = b.maxQueuedTotal;
        this.maxNestingDepth = b.maxNestingDepth;
        this.maxDecodedValues = b.maxDecodedValues;
        this.maxDeviceCacheEntries = b.maxDeviceCacheEntries;
        this.maxIAmPerSecond = b.maxIAmPerSecond;
        this.maxEventNotificationsPerSecond = b.maxEventNotificationsPerSecond;
        this.maxCovSubscriptions = b.maxCovSubscriptions;
        this.maxCovSubscriptionsPerDevice = b.maxCovSubscriptionsPerDevice;
        this.notificationBufferSize = b.notificationBufferSize;
        this.overflowPolicy = b.overflowPolicy;
        this.maxConcurrentDiscoveries = b.maxConcurrentDiscoveries;
        this.maxPendingResolutions = b.maxPendingResolutions;
        this.maxPublisherSubscribers = b.maxPublisherSubscribers;
        this.breakerThreshold = b.breakerThreshold;
        this.breakerOpenDuration = b.breakerOpenDuration;
        this.maxDiagnosticEventsPerSecond = b.maxDiagnosticEventsPerSecond;
        this.maxObjectListSize = b.maxObjectListSize;
        this.maxBatchReferences = b.maxBatchReferences;
        this.propertiesPerRequest = b.propertiesPerRequest;
        this.maxConcurrentBatchChunks = b.maxConcurrentBatchChunks;
        this.maxConcurrentHelperOperations = b.maxConcurrentHelperOperations;
        this.maxMonitors = b.maxMonitors;
    }

    /** The defaults. */
    public static ClientLimits defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Largest APDU this client accepts in a response (announced in every request): 1476 on BACnet/IP. */
    public int maxApduLengthAccepted() {
        return maxApduLengthAccepted;
    }

    /**
     * Most segments accepted in one segmented response (with the APDU size it caps reassembly memory), and most
     * segments of one segmented request.
     */
    public int maxSegmentsAccepted() {
        return maxSegmentsAccepted;
    }

    /** Largest window this client accepts when receiving segments (1..127). */
    public int windowSize() {
        return windowSize;
    }

    /** Confirmed requests outstanding per device at once; more wait in the device's queue. */
    public int maxInFlightPerDevice() {
        return maxInFlightPerDevice;
    }

    /** Requests waiting per device; beyond it a request fails at once with {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}. */
    public int maxQueuedPerDevice() {
        return maxQueuedPerDevice;
    }

    /** Confirmed requests outstanding over all devices. */
    public int maxInFlightTotal() {
        return maxInFlightTotal;
    }

    /**
     * Requests waiting over all devices; beyond it a request that would have to wait fails at once with
     * {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}. Default 4096.
     */
    public int maxQueuedTotal() {
        return maxQueuedTotal;
    }

    /** Deepest nesting of opening tags accepted in a decoded value. */
    public int maxNestingDepth() {
        return maxNestingDepth;
    }

    /** Most values (primitives and constructed) decoded from one APDU. */
    public int maxDecodedValues() {
        return maxDecodedValues;
    }

    /** Most devices kept in the discovery cache. */
    public int maxDeviceCacheEntries() {
        return maxDeviceCacheEntries;
    }

    /** I-Am messages processed per second; the excess is dropped and counted. */
    public int maxIAmPerSecond() {
        return maxIAmPerSecond;
    }

    /**
     * Event notifications (confirmed and unconfirmed) processed per second while the application listens to them; the
     * excess is dropped unanswered and counted.
     */
    public int maxEventNotificationsPerSecond() {
        return maxEventNotificationsPerSecond;
    }

    /** COV subscriptions held at once. */
    public int maxCovSubscriptions() {
        return maxCovSubscriptions;
    }

    /** COV subscriptions held at once with one device. */
    public int maxCovSubscriptionsPerDevice() {
        return maxCovSubscriptionsPerDevice;
    }

    /** Items buffered per Flow subscriber before {@link #overflowPolicy()} applies. */
    public int notificationBufferSize() {
        return notificationBufferSize;
    }

    public OverflowPolicy overflowPolicy() {
        return overflowPolicy;
    }

    /** Discovery and Who-Has collections running at once. */
    public int maxConcurrentDiscoveries() {
        return maxConcurrentDiscoveries;
    }

    /** Devices being located by Who-Is at once. */
    public int maxPendingResolutions() {
        return maxPendingResolutions;
    }

    /** Subscribers of the discovered-devices publisher. */
    public int maxPublisherSubscribers() {
        return maxPublisherSubscribers;
    }

    /** Consecutive timeouts after which a device is skipped for {@link #breakerOpenDuration()}; 0 disables it. */
    public int breakerThreshold() {
        return breakerThreshold;
    }

    public Duration breakerOpenDuration() {
        return breakerOpenDuration;
    }

    /** Diagnostic events emitted per second and per kind; the excess is counted, not delivered. */
    public int maxDiagnosticEventsPerSecond() {
        return maxDiagnosticEventsPerSecond;
    }

    /** Most elements of an Object_List that {@code readObjectList} accepts. */
    public int maxObjectListSize() {
        return maxObjectListSize;
    }

    /** Most properties of one {@code readBatch}. */
    public int maxBatchReferences() {
        return maxBatchReferences;
    }

    /** Properties that {@code readBatch} asks for in one request. */
    public int propertiesPerRequest() {
        return propertiesPerRequest;
    }

    /** Requests that one batch or object list read has running at once. */
    public int maxConcurrentBatchChunks() {
        return maxConcurrentBatchChunks;
    }

    /** {@code readObjectList} and {@code readBatch} operations running at once. */
    public int maxConcurrentHelperOperations() {
        return maxConcurrentHelperOperations;
    }

    /** Subscribers of {@code monitor} publishers at once. */
    public int maxMonitors() {
        return maxMonitors;
    }

    /** Reassembly bound in octets: segments × APDU size. */
    public int maxReassemblyLength() {
        return Math.multiplyExact(maxSegmentsAccepted, maxApduLengthAccepted);
    }

    /** Builder of {@link ClientLimits}. Every setter validates its argument. */
    public static final class Builder {
        private int maxApduLengthAccepted = 1476;
        private int maxSegmentsAccepted = 64;
        private int windowSize = 16;
        private int maxInFlightPerDevice = 8;
        private int maxQueuedPerDevice = 64;
        private int maxInFlightTotal = 512;
        private int maxQueuedTotal = 4096;
        private int maxNestingDepth = 32;
        private int maxDecodedValues = 10_000;
        private int maxDeviceCacheEntries = 10_000;
        private int maxIAmPerSecond = 200;
        private int maxEventNotificationsPerSecond = 100;
        private int maxCovSubscriptions = 1_000;
        private int maxCovSubscriptionsPerDevice = 64;
        private int notificationBufferSize = 256;
        private OverflowPolicy overflowPolicy = OverflowPolicy.DROP_OLDEST;
        private int maxConcurrentDiscoveries = 16;
        private int maxPendingResolutions = 256;
        private int maxPublisherSubscribers = 64;
        private int breakerThreshold = 5;
        private Duration breakerOpenDuration = Duration.ofSeconds(30);
        private int maxDiagnosticEventsPerSecond = 100;
        private int maxObjectListSize = 10_000;
        private int maxBatchReferences = 10_000;
        private int propertiesPerRequest = 20;
        private int maxConcurrentBatchChunks = 2;
        private int maxConcurrentHelperOperations = 64;
        private int maxMonitors = 1_000;

        private Builder() {
        }

        public Builder maxApduLengthAccepted(int octets) {
            if (!APDU_SIZES.contains(octets)) {
                throw new IllegalArgumentException("max APDU length must be one of " + APDU_SIZES);
            }
            this.maxApduLengthAccepted = octets;
            return this;
        }

        public Builder maxSegmentsAccepted(int segments) {
            if (!SEGMENT_COUNTS.contains(segments)) {
                throw new IllegalArgumentException("max segments must be one of " + SEGMENT_COUNTS);
            }
            this.maxSegmentsAccepted = segments;
            return this;
        }

        public Builder windowSize(int size) {
            this.windowSize = range(size, 1, 127, "window size");
            return this;
        }

        public Builder maxInFlightPerDevice(int n) {
            this.maxInFlightPerDevice = range(n, 1, 255, "in-flight per device");
            return this;
        }

        public Builder maxQueuedPerDevice(int n) {
            this.maxQueuedPerDevice = range(n, 0, 100_000, "queued per device");
            return this;
        }

        public Builder maxInFlightTotal(int n) {
            this.maxInFlightTotal = range(n, 1, 100_000, "in-flight total");
            return this;
        }

        /** Requests waiting over all devices, 0 to 1000000; 0 means that no request waits. Default 4096. */
        public Builder maxQueuedTotal(int n) {
            this.maxQueuedTotal = range(n, 0, 1_000_000, "queued total");
            return this;
        }

        public Builder maxNestingDepth(int n) {
            this.maxNestingDepth = range(n, 1, 255, "nesting depth");
            return this;
        }

        public Builder maxDecodedValues(int n) {
            this.maxDecodedValues = range(n, 1, 1_000_000, "decoded values");
            return this;
        }

        public Builder maxDeviceCacheEntries(int n) {
            this.maxDeviceCacheEntries = range(n, 1, 1_000_000, "device cache entries");
            return this;
        }

        public Builder maxIAmPerSecond(int n) {
            this.maxIAmPerSecond = range(n, 1, 1_000_000, "I-Am per second");
            return this;
        }

        public Builder maxEventNotificationsPerSecond(int n) {
            this.maxEventNotificationsPerSecond = range(n, 1, 1_000_000, "event notifications per second");
            return this;
        }

        public Builder maxCovSubscriptions(int n) {
            this.maxCovSubscriptions = range(n, 0, 1_000_000, "COV subscriptions");
            return this;
        }

        public Builder maxCovSubscriptionsPerDevice(int n) {
            this.maxCovSubscriptionsPerDevice = range(n, 0, 1_000_000, "COV subscriptions per device");
            return this;
        }

        public Builder notificationBufferSize(int n) {
            this.notificationBufferSize = range(n, 1, 1_000_000, "notification buffer");
            return this;
        }

        public Builder overflowPolicy(OverflowPolicy policy) {
            this.overflowPolicy = Objects.requireNonNull(policy, "policy");
            return this;
        }

        public Builder maxConcurrentDiscoveries(int n) {
            this.maxConcurrentDiscoveries = range(n, 1, 10_000, "concurrent discoveries");
            return this;
        }

        public Builder maxPendingResolutions(int n) {
            this.maxPendingResolutions = range(n, 1, 1_000_000, "pending resolutions");
            return this;
        }

        public Builder maxPublisherSubscribers(int n) {
            this.maxPublisherSubscribers = range(n, 1, 10_000, "publisher subscribers");
            return this;
        }

        public Builder breakerThreshold(int n) {
            this.breakerThreshold = range(n, 0, 1_000, "breaker threshold");
            return this;
        }

        public Builder breakerOpenDuration(Duration d) {
            Objects.requireNonNull(d, "duration");
            if (d.isNegative() || d.isZero() || d.compareTo(Duration.ofHours(1)) > 0) {
                throw new IllegalArgumentException("breaker open duration must be in (0, 1 h]");
            }
            this.breakerOpenDuration = d;
            return this;
        }

        public Builder maxDiagnosticEventsPerSecond(int n) {
            this.maxDiagnosticEventsPerSecond = range(n, 1, 1_000_000, "diagnostic events per second");
            return this;
        }

        public Builder maxObjectListSize(int n) {
            this.maxObjectListSize = range(n, 1, 1_000_000, "object list size");
            return this;
        }

        public Builder maxBatchReferences(int n) {
            this.maxBatchReferences = range(n, 1, 1_000_000, "batch references");
            return this;
        }

        public Builder propertiesPerRequest(int n) {
            this.propertiesPerRequest = range(n, 1, 1_000, "properties per request");
            return this;
        }

        public Builder maxConcurrentBatchChunks(int n) {
            this.maxConcurrentBatchChunks = range(n, 1, 255, "concurrent batch chunks");
            return this;
        }

        public Builder maxConcurrentHelperOperations(int n) {
            this.maxConcurrentHelperOperations = range(n, 1, 10_000, "concurrent helper operations");
            return this;
        }

        public Builder maxMonitors(int n) {
            this.maxMonitors = range(n, 0, 1_000_000, "monitors");
            return this;
        }

        public ClientLimits build() {
            return new ClientLimits(this);
        }

        private static int range(int value, int min, int max, String what) {
            if (value < min || value > max) {
                throw new IllegalArgumentException(what + " out of range " + min + ".." + max + ": " + value);
            }
            return value;
        }
    }
}
