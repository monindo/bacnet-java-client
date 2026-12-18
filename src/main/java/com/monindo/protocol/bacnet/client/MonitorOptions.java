package com.monindo.protocol.bacnet.client;

import java.time.Duration;
import java.util.Objects;

/**
 * How {@link BACnetClient#monitor BACnetClient.monitor} follows a value: with a COV subscription if the device
 * accepts it, else with reads at intervals. Instances are immutable: each method returns new options.
 *
 * {@snippet class=JavadocSnippetsTest region=monitor}
 */
public final class MonitorOptions {

    /** Default poll interval: 10 seconds. */
    public static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(10);
    /** Shortest poll interval accepted. */
    public static final Duration MIN_POLL_INTERVAL = Duration.ofSeconds(1);
    /** Longest poll interval accepted. */
    public static final Duration MAX_POLL_INTERVAL = Duration.ofDays(1);

    private final Duration pollInterval;
    private final CovOptions cov;
    private final boolean pollOnly;

    private MonitorOptions(Duration pollInterval, CovOptions cov, boolean pollOnly) {
        this.pollInterval = pollInterval;
        this.cov = cov;
        this.pollOnly = pollOnly;
    }

    /**
     * The default options: COV, with unconfirmed notifications and a lifetime of 5 minutes; else reads every 10 s.
     *
     * @return the default options
     */
    public static MonitorOptions defaults() {
        return new MonitorOptions(DEFAULT_POLL_INTERVAL, CovOptions.defaults(), false);
    }

    /**
     * Sets the time between two reads, when the client reads the value at intervals.
     *
     * @param interval the time, from {@link #MIN_POLL_INTERVAL} to {@link #MAX_POLL_INTERVAL}
     * @return new options, with this interval
     * @throws IllegalArgumentException if the time is out of range
     */
    public MonitorOptions pollInterval(Duration interval) {
        Objects.requireNonNull(interval, "interval");
        if (interval.compareTo(MIN_POLL_INTERVAL) < 0 || interval.compareTo(MAX_POLL_INTERVAL) > 0) {
            throw new IllegalArgumentException(
                    "poll interval must be between " + MIN_POLL_INTERVAL + " and " + MAX_POLL_INTERVAL);
        }
        return new MonitorOptions(interval, cov, pollOnly);
    }

    /**
     * Sets the options of the COV subscription: confirmed or unconfirmed, the lifetime, and the COV increment. An
     * increment needs {@link CovOptions#property(PropertyReference)}, which must then be the monitored property.
     *
     * @param options the options of the subscription
     * @return new options, with these COV options
     */
    public MonitorOptions cov(CovOptions options) {
        return new MonitorOptions(pollInterval, Objects.requireNonNull(options, "options"), pollOnly);
    }

    /**
     * Reads the value at intervals, without a COV subscription.
     *
     * @return new options, without COV
     */
    public MonitorOptions pollOnly() {
        return new MonitorOptions(pollInterval, cov, true);
    }

    /**
     * The time between two reads.
     *
     * @return the time; default {@link #DEFAULT_POLL_INTERVAL}
     */
    public Duration pollInterval() {
        return pollInterval;
    }

    /**
     * The options of the COV subscription.
     *
     * @return the options; default {@link CovOptions#defaults()}
     */
    public CovOptions cov() {
        return cov;
    }

    /**
     * Whether the client only reads the value at intervals, without a COV subscription.
     *
     * @return {@code true} after {@link #pollOnly()}
     */
    public boolean isPollOnly() {
        return pollOnly;
    }
}
