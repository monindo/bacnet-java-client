package com.monindo.protocol.bacnet.client;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/**
 * The limits of a {@link BACnetClient}: queues, buffers, decoders, rates and the size of operations. Each limit
 * has a default that suits a supervisor that polls one BACnet/IP network; change one only for a known reason. A
 * client on a {@link com.monindo.protocol.bacnet.node.BACnetNode BACnetNode} takes the limits of its transactions and
 * decoders from {@link com.monindo.protocol.bacnet.node.NodeLimits NodeLimits}.
 *
 * {@snippet class=JavadocSnippetsTest region=client-limits}
 *
 * <p>Instances are immutable and thread-safe.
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

    /**
     * The default limits.
     *
     * @return the limits with all defaults
     */
    public static ClientLimits defaults() {
        return builder().build();
    }

    /**
     * Makes a builder, with all defaults.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * The largest APDU that the client accepts in an answer, in octets. The client gives it in each request.
     *
     * @return 50, 128, 206, 480, 1024 or 1476; default 1476
     */
    public int maxApduLengthAccepted() {
        return maxApduLengthAccepted;
    }

    /**
     * The largest number of segments of one segmented answer, and of one segmented request. With the APDU size, it
     * limits the memory that reassembles an answer.
     *
     * @return 2, 4, 8, 16, 32 or 64; default 64
     */
    public int maxSegmentsAccepted() {
        return maxSegmentsAccepted;
    }

    /**
     * The largest window that the client accepts when it receives segments: the number of segments that the sender
     * sends before it waits for an acknowledgment.
     *
     * @return 1 to 127; default 16
     */
    public int windowSize() {
        return windowSize;
    }

    /**
     * The largest number of confirmed requests to one device that wait for an answer at the same time. The other
     * requests wait in the queue of the device.
     *
     * @return 1 to 255; default 8
     */
    public int maxInFlightPerDevice() {
        return maxInFlightPerDevice;
    }

    /**
     * The largest number of requests in the queue of one device. When the queue is full, a request fails at once with a
     * {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}.
     *
     * @return 0 to 100000; default 64
     */
    public int maxQueuedPerDevice() {
        return maxQueuedPerDevice;
    }

    /**
     * The largest number of confirmed requests, to all devices, that wait for an answer at the same time.
     *
     * @return 1 to 100000; default 512
     */
    public int maxInFlightTotal() {
        return maxInFlightTotal;
    }

    /**
     * The largest number of requests in the queues of all devices. When they are full, a request that must wait fails
     * at once with a {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}.
     *
     * @return 0 to 1000000; 0 means that no request waits; default 4096
     */
    public int maxQueuedTotal() {
        return maxQueuedTotal;
    }

    /**
     * The deepest nesting of constructed values that the client decodes.
     *
     * @return 1 to 255; default 32
     */
    public int maxNestingDepth() {
        return maxNestingDepth;
    }

    /**
     * The largest number of values, primitive and constructed, that the client decodes from one APDU.
     *
     * @return 1 to 1000000; default 10000
     */
    public int maxDecodedValues() {
        return maxDecodedValues;
    }

    /**
     * The largest number of devices in the address cache.
     *
     * @return 1 to 1000000; default 10000
     */
    public int maxDeviceCacheEntries() {
        return maxDeviceCacheEntries;
    }

    /**
     * The largest number of I-Am messages that the client processes in one second. The client drops and counts the
     * others.
     *
     * @return 1 to 1000000; default 200
     */
    public int maxIAmPerSecond() {
        return maxIAmPerSecond;
    }

    /**
     * The largest number of event notifications, confirmed and unconfirmed, that the client processes in one second
     * while the application listens to them. The client drops and counts the others, without an answer.
     *
     * @return 1 to 1000000; default 100
     */
    public int maxEventNotificationsPerSecond() {
        return maxEventNotificationsPerSecond;
    }

    /**
     * The largest number of COV subscriptions at the same time.
     *
     * @return 0 to 1000000; default 1000
     */
    public int maxCovSubscriptions() {
        return maxCovSubscriptions;
    }

    /**
     * The largest number of COV subscriptions with one device at the same time.
     *
     * @return 0 to 1000000; default 64
     */
    public int maxCovSubscriptionsPerDevice() {
        return maxCovSubscriptionsPerDevice;
    }

    /**
     * The number of items in the buffer of one Flow subscriber. When the buffer is full, the {@link #overflowPolicy()}
     * applies.
     *
     * @return 1 to 1000000; default 256
     */
    public int notificationBufferSize() {
        return notificationBufferSize;
    }

    /**
     * What the client does when the buffer of a Flow subscriber is full.
     *
     * @return the policy; default {@link OverflowPolicy#DROP_OLDEST}
     */
    public OverflowPolicy overflowPolicy() {
        return overflowPolicy;
    }

    /**
     * The largest number of discoveries and Who-Has collections that run at the same time.
     *
     * @return 1 to 10000; default 16
     */
    public int maxConcurrentDiscoveries() {
        return maxConcurrentDiscoveries;
    }

    /**
     * The largest number of devices whose address the client looks for with a Who-Is at the same time.
     *
     * @return 1 to 1000000; default 256
     */
    public int maxPendingResolutions() {
        return maxPendingResolutions;
    }

    /**
     * The largest number of subscribers of the publisher of discovered devices.
     *
     * @return 1 to 10000; default 64
     */
    public int maxPublisherSubscribers() {
        return maxPublisherSubscribers;
    }

    /**
     * The number of timeouts in a row after which the client skips a device for {@link #breakerOpenDuration()}.
     *
     * @return 0 to 1000; 0 never skips a device; default 5
     */
    public int breakerThreshold() {
        return breakerThreshold;
    }

    /**
     * How long the client skips a device after {@link #breakerThreshold()} timeouts in a row.
     *
     * @return more than 0, up to 1 h; default 30 s
     */
    public Duration breakerOpenDuration() {
        return breakerOpenDuration;
    }

    /**
     * The largest number of diagnostic events of one kind in one second. The client counts the others, and does not
     * deliver them.
     *
     * @return 1 to 1000000; default 100
     */
    public int maxDiagnosticEventsPerSecond() {
        return maxDiagnosticEventsPerSecond;
    }

    /**
     * The largest number of elements of an Object_List that {@link
     * BACnetClient#readObjectList(com.monindo.protocol.bacnet.DeviceIdentifier) readObjectList} accepts.
     *
     * @return 1 to 1000000; default 10000
     */
    public int maxObjectListSize() {
        return maxObjectListSize;
    }

    /**
     * The largest number of properties of one {@link
     * BACnetClient#readBatch(com.monindo.protocol.bacnet.DeviceIdentifier, java.util.List) readBatch}.
     *
     * @return 1 to 1000000; default 10000
     */
    public int maxBatchReferences() {
        return maxBatchReferences;
    }

    /**
     * The number of properties that {@code readBatch} asks for in one request.
     *
     * @return 1 to 1000; default 20
     */
    public int propertiesPerRequest() {
        return propertiesPerRequest;
    }

    /**
     * The largest number of requests that one {@code readBatch} or {@code readObjectList} runs at the same time.
     *
     * @return 1 to 255; default 2
     */
    public int maxConcurrentBatchChunks() {
        return maxConcurrentBatchChunks;
    }

    /**
     * The largest number of {@code readObjectList} and {@code readBatch} operations that run at the same time.
     *
     * @return 1 to 10000; default 64
     */
    public int maxConcurrentHelperOperations() {
        return maxConcurrentHelperOperations;
    }

    /**
     * The largest number of subscribers of {@code monitor} publishers at the same time.
     *
     * @return 0 to 1000000; default 1000
     */
    public int maxMonitors() {
        return maxMonitors;
    }

    /**
     * The largest segmented answer that the client reassembles, in octets: {@link #maxSegmentsAccepted()} ×
     * {@link #maxApduLengthAccepted()}.
     *
     * @return the number of octets
     */
    public int maxReassemblyLength() {
        return Math.multiplyExact(maxSegmentsAccepted, maxApduLengthAccepted);
    }

    /** The builder of {@link ClientLimits}. Each method checks its argument. A builder is not thread-safe. */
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

        /**
         * Sets the largest APDU that the client accepts in an answer, in octets. The client gives it in each request.
         * Default 1476.
         *
         * @param octets 50, 128, 206, 480, 1024 or 1476
         * @return this builder
         * @throws IllegalArgumentException if {@code octets} is out of range
         */
        public Builder maxApduLengthAccepted(int octets) {
            if (!APDU_SIZES.contains(octets)) {
                throw new IllegalArgumentException("max APDU length must be one of " + APDU_SIZES);
            }
            this.maxApduLengthAccepted = octets;
            return this;
        }

        /**
         * Sets the largest number of segments of one segmented answer, and of one segmented request. With the APDU
         * size, it limits the memory that reassembles an answer. Default 64.
         *
         * @param segments 2, 4, 8, 16, 32 or 64
         * @return this builder
         * @throws IllegalArgumentException if {@code segments} is out of range
         */
        public Builder maxSegmentsAccepted(int segments) {
            if (!SEGMENT_COUNTS.contains(segments)) {
                throw new IllegalArgumentException("max segments must be one of " + SEGMENT_COUNTS);
            }
            this.maxSegmentsAccepted = segments;
            return this;
        }

        /**
         * Sets the largest window that the client accepts when it receives segments: the number of segments that the
         * sender sends before it waits for an acknowledgment. Default 16.
         *
         * @param size 1 to 127
         * @return this builder
         * @throws IllegalArgumentException if {@code size} is out of range
         */
        public Builder windowSize(int size) {
            this.windowSize = range(size, 1, 127, "window size");
            return this;
        }

        /**
         * Sets the largest number of confirmed requests to one device that wait for an answer at the same time. The
         * other requests wait in the queue of the device. Default 8.
         *
         * @param n 1 to 255
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxInFlightPerDevice(int n) {
            this.maxInFlightPerDevice = range(n, 1, 255, "in-flight per device");
            return this;
        }

        /**
         * Sets the largest number of requests in the queue of one device. When the queue is full, a request fails at
         * once with a {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}. Default 64.
         *
         * @param n 0 to 100000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxQueuedPerDevice(int n) {
            this.maxQueuedPerDevice = range(n, 0, 100_000, "queued per device");
            return this;
        }

        /**
         * Sets the largest number of confirmed requests, to all devices, that wait for an answer at the same time.
         * Default 512.
         *
         * @param n 1 to 100000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxInFlightTotal(int n) {
            this.maxInFlightTotal = range(n, 1, 100_000, "in-flight total");
            return this;
        }

        /**
         * Sets the largest number of requests in the queues of all devices. When they are full, a request that must
         * wait fails at once with a {@link com.monindo.protocol.bacnet.BACnetOverloadException
         * BACnetOverloadException}. Default 4096.
         *
         * @param n 0 to 1000000; 0 means that no request waits
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxQueuedTotal(int n) {
            this.maxQueuedTotal = range(n, 0, 1_000_000, "queued total");
            return this;
        }

        /**
         * Sets the deepest nesting of constructed values that the client decodes. Default 32.
         *
         * @param n 1 to 255
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxNestingDepth(int n) {
            this.maxNestingDepth = range(n, 1, 255, "nesting depth");
            return this;
        }

        /**
         * Sets the largest number of values, primitive and constructed, that the client decodes from one APDU. Default
         * 10000.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxDecodedValues(int n) {
            this.maxDecodedValues = range(n, 1, 1_000_000, "decoded values");
            return this;
        }

        /**
         * Sets the largest number of devices in the address cache. Default 10000.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxDeviceCacheEntries(int n) {
            this.maxDeviceCacheEntries = range(n, 1, 1_000_000, "device cache entries");
            return this;
        }

        /**
         * Sets the largest number of I-Am messages that the client processes in one second. The client drops and counts
         * the others. Default 200.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxIAmPerSecond(int n) {
            this.maxIAmPerSecond = range(n, 1, 1_000_000, "I-Am per second");
            return this;
        }

        /**
         * Sets the largest number of event notifications, confirmed and unconfirmed, that the client processes in one
         * second while the application listens to them. The client drops and counts the others, without an answer.
         * Default 100.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxEventNotificationsPerSecond(int n) {
            this.maxEventNotificationsPerSecond = range(n, 1, 1_000_000, "event notifications per second");
            return this;
        }

        /**
         * Sets the largest number of COV subscriptions at the same time. Default 1000.
         *
         * @param n 0 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxCovSubscriptions(int n) {
            this.maxCovSubscriptions = range(n, 0, 1_000_000, "COV subscriptions");
            return this;
        }

        /**
         * Sets the largest number of COV subscriptions with one device at the same time. Default 64.
         *
         * @param n 0 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxCovSubscriptionsPerDevice(int n) {
            this.maxCovSubscriptionsPerDevice = range(n, 0, 1_000_000, "COV subscriptions per device");
            return this;
        }

        /**
         * Sets the number of items in the buffer of one Flow subscriber. When the buffer is full, the {@link
         * #overflowPolicy()} applies. Default 256.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder notificationBufferSize(int n) {
            this.notificationBufferSize = range(n, 1, 1_000_000, "notification buffer");
            return this;
        }

        /**
         * Sets what the client does when the buffer of a Flow subscriber is full. Default
         * {@link OverflowPolicy#DROP_OLDEST}.
         *
         * @param policy the policy
         * @return this builder
         */
        public Builder overflowPolicy(OverflowPolicy policy) {
            this.overflowPolicy = Objects.requireNonNull(policy, "policy");
            return this;
        }

        /**
         * Sets the largest number of discoveries and Who-Has collections that run at the same time. Default 16.
         *
         * @param n 1 to 10000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxConcurrentDiscoveries(int n) {
            this.maxConcurrentDiscoveries = range(n, 1, 10_000, "concurrent discoveries");
            return this;
        }

        /**
         * Sets the largest number of devices whose address the client looks for with a Who-Is at the same time. Default
         * 256.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxPendingResolutions(int n) {
            this.maxPendingResolutions = range(n, 1, 1_000_000, "pending resolutions");
            return this;
        }

        /**
         * Sets the largest number of subscribers of the publisher of discovered devices. Default 64.
         *
         * @param n 1 to 10000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxPublisherSubscribers(int n) {
            this.maxPublisherSubscribers = range(n, 1, 10_000, "publisher subscribers");
            return this;
        }

        /**
         * Sets the number of timeouts in a row after which the client skips a device for {@link
         * #breakerOpenDuration()}. Default 5.
         *
         * @param n 0 to 1000; 0 never skips a device
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder breakerThreshold(int n) {
            this.breakerThreshold = range(n, 0, 1_000, "breaker threshold");
            return this;
        }

        /**
         * Sets how long the client skips a device after {@link ClientLimits#breakerThreshold()} timeouts in a row.
         * Default 30 s.
         *
         * @param d more than 0, up to 1 h
         * @return this builder
         * @throws IllegalArgumentException if {@code d} is out of range
         */
        public Builder breakerOpenDuration(Duration d) {
            Objects.requireNonNull(d, "duration");
            if (d.isNegative() || d.isZero() || d.compareTo(Duration.ofHours(1)) > 0) {
                throw new IllegalArgumentException("breaker open duration must be in (0, 1 h]");
            }
            this.breakerOpenDuration = d;
            return this;
        }

        /**
         * Sets the largest number of diagnostic events of one kind in one second. The client counts the others, and
         * does not deliver them. Default 100.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxDiagnosticEventsPerSecond(int n) {
            this.maxDiagnosticEventsPerSecond = range(n, 1, 1_000_000, "diagnostic events per second");
            return this;
        }

        /**
         * Sets the largest number of elements of an Object_List that {@link
         * BACnetClient#readObjectList(com.monindo.protocol.bacnet.DeviceIdentifier) readObjectList} accepts. Default
         * 10000.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxObjectListSize(int n) {
            this.maxObjectListSize = range(n, 1, 1_000_000, "object list size");
            return this;
        }

        /**
         * Sets the largest number of properties of one {@link
         * BACnetClient#readBatch(com.monindo.protocol.bacnet.DeviceIdentifier, java.util.List) readBatch}. Default
         * 10000.
         *
         * @param n 1 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxBatchReferences(int n) {
            this.maxBatchReferences = range(n, 1, 1_000_000, "batch references");
            return this;
        }

        /**
         * Sets the number of properties that {@code readBatch} asks for in one request. Default 20.
         *
         * @param n 1 to 1000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder propertiesPerRequest(int n) {
            this.propertiesPerRequest = range(n, 1, 1_000, "properties per request");
            return this;
        }

        /**
         * Sets the largest number of requests that one {@code readBatch} or {@code readObjectList} runs at the same
         * time. Default 2.
         *
         * @param n 1 to 255
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxConcurrentBatchChunks(int n) {
            this.maxConcurrentBatchChunks = range(n, 1, 255, "concurrent batch chunks");
            return this;
        }

        /**
         * Sets the largest number of {@code readObjectList} and {@code readBatch} operations that run at the same time.
         * Default 64.
         *
         * @param n 1 to 10000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxConcurrentHelperOperations(int n) {
            this.maxConcurrentHelperOperations = range(n, 1, 10_000, "concurrent helper operations");
            return this;
        }

        /**
         * Sets the largest number of subscribers of {@code monitor} publishers at the same time. Default 1000.
         *
         * @param n 0 to 1000000
         * @return this builder
         * @throws IllegalArgumentException if {@code n} is out of range
         */
        public Builder maxMonitors(int n) {
            this.maxMonitors = range(n, 0, 1_000_000, "monitors");
            return this;
        }

        /**
         * Makes the limits.
         *
         * @return the limits
         */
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
