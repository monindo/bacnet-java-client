package com.monindo.protocol.bacnet.client;

import java.time.Duration;
import java.util.Objects;

/**
 * How {@link BACnetClient#monitor} watches a value: with a COV subscription when the device accepts it, else by
 * polling. Immutable: each method returns a new instance.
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

    /** Poll interval of 10 s, unconfirmed COV notifications, COV lifetime of 5 minutes. */
    public static MonitorOptions defaults() {
        return new MonitorOptions(DEFAULT_POLL_INTERVAL, CovOptions.defaults(), false);
    }

    /** Time between two reads when the value is polled, 1 s to 1 day. */
    public MonitorOptions pollInterval(Duration interval) {
        Objects.requireNonNull(interval, "interval");
        if (interval.compareTo(MIN_POLL_INTERVAL) < 0 || interval.compareTo(MAX_POLL_INTERVAL) > 0) {
            throw new IllegalArgumentException(
                    "poll interval must be between " + MIN_POLL_INTERVAL + " and " + MAX_POLL_INTERVAL);
        }
        return new MonitorOptions(interval, cov, pollOnly);
    }

    /**
     * The COV subscription: confirmed or unconfirmed, lifetime, and COV increment. An increment needs
     * {@link CovOptions#property}, which must then be the monitored property.
     */
    public MonitorOptions cov(CovOptions options) {
        return new MonitorOptions(pollInterval, Objects.requireNonNull(options, "options"), pollOnly);
    }

    /** No COV subscription: poll only. */
    public MonitorOptions pollOnly() {
        return new MonitorOptions(pollInterval, cov, true);
    }

    public Duration pollInterval() {
        return pollInterval;
    }

    public CovOptions cov() {
        return cov;
    }

    public boolean isPollOnly() {
        return pollOnly;
    }
}
