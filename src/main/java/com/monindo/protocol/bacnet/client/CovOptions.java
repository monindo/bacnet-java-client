package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.PropertyReference;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * The options of a COV subscription: confirmed or unconfirmed notifications, the lifetime, and for
 * SubscribeCOVProperty the property and an optional COV increment. Instances are immutable: each method returns
 * new options.
 *
 * <p>A lifetime is always finite: the client renews the subscription at 80 % of the lifetime, and cancels it when
 * the subscriber cancels.
 */
public final class CovOptions {

    /** Default lifetime: 5 minutes. */
    public static final Duration DEFAULT_LIFETIME = Duration.ofMinutes(5);
    /** Shortest lifetime accepted. */
    public static final Duration MIN_LIFETIME = Duration.ofSeconds(10);
    /** The longest lifetime: one day. A longer lifetime would make the renewal of little use. */
    public static final Duration MAX_LIFETIME = Duration.ofDays(1);

    private final boolean confirmed;
    private final Duration lifetime;
    private final PropertyReference property;
    private final Float covIncrement;

    private CovOptions(boolean confirmed, Duration lifetime, PropertyReference property, Float covIncrement) {
        Objects.requireNonNull(lifetime, "lifetime");
        if (lifetime.compareTo(MIN_LIFETIME) < 0 || lifetime.compareTo(MAX_LIFETIME) > 0) {
            throw new IllegalArgumentException("lifetime must be between " + MIN_LIFETIME + " and " + MAX_LIFETIME);
        }
        if (covIncrement != null && (covIncrement.isNaN() || covIncrement.isInfinite() || covIncrement < 0)) {
            throw new IllegalArgumentException("COV increment must be a finite, non-negative number");
        }
        if (covIncrement != null && property == null) {
            throw new IllegalArgumentException("a COV increment needs a monitored property (SubscribeCOVProperty)");
        }
        this.confirmed = confirmed;
        this.lifetime = lifetime;
        this.property = property;
        this.covIncrement = covIncrement;
    }

    /**
     * The default options: unconfirmed notifications, a lifetime of {@link #DEFAULT_LIFETIME}, and the whole object
     * (SubscribeCOV).
     *
     * @return the default options
     */
    public static CovOptions defaults() {
        return new CovOptions(false, DEFAULT_LIFETIME, null, null);
    }

    /**
     * Sets whether the device sends confirmed notifications. A confirmed notification needs an answer from the
     * client, so the device knows if the client received it.
     *
     * @param confirmed {@code true} for confirmed notifications
     * @return new options
     */
    public CovOptions confirmed(boolean confirmed) {
        return new CovOptions(confirmed, lifetime, property, covIncrement);
    }

    /**
     * Sets the lifetime of the subscription.
     *
     * @param lifetime the lifetime, from {@link #MIN_LIFETIME} to {@link #MAX_LIFETIME}
     * @return new options
     * @throws IllegalArgumentException if the lifetime is out of range
     */
    public CovOptions lifetime(Duration lifetime) {
        return new CovOptions(confirmed, lifetime, property, covIncrement);
    }

    /**
     * Follows one property, with SubscribeCOVProperty, instead of the whole object.
     *
     * @param property the property
     * @return new options
     */
    public CovOptions property(PropertyReference property) {
        return new CovOptions(confirmed, lifetime, Objects.requireNonNull(property, "property"), covIncrement);
    }

    /**
     * Sets the COV increment of a SubscribeCOVProperty: the smallest change of the value that causes a
     * notification. It needs {@link #property(PropertyReference)}.
     *
     * @param increment the increment, a finite number, 0 or more
     * @return new options
     * @throws IllegalArgumentException if the increment is negative or not finite, or no property is set
     */
    public CovOptions covIncrement(float increment) {
        return new CovOptions(confirmed, lifetime, property, increment);
    }

    /**
     * Whether the device sends confirmed notifications.
     *
     * @return {@code true} for confirmed notifications; default {@code false}
     */
    public boolean isConfirmed() {
        return confirmed;
    }

    /**
     * The lifetime of the subscription.
     *
     * @return the lifetime; default {@link #DEFAULT_LIFETIME}
     */
    public Duration lifetime() {
        return lifetime;
    }

    /**
     * The property that SubscribeCOVProperty follows.
     *
     * @return the property, or empty for the whole object
     */
    public Optional<PropertyReference> property() {
        return Optional.ofNullable(property);
    }

    /**
     * The COV increment.
     *
     * @return the increment, or empty if the device uses its own
     */
    public Optional<Float> covIncrement() {
        return Optional.ofNullable(covIncrement);
    }
}
