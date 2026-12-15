package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.PropertyReference;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * How to subscribe: confirmed or unconfirmed notifications, lifetime, and for SubscribeCOVProperty the monitored
 * property and an optional COV increment. Lifetimes are always finite: the library renews the subscription before it
 * expires (at 80 % of the lifetime) and cancels it when the subscriber cancels.
 */
public final class CovOptions {

    /** Default lifetime: 5 minutes. */
    public static final Duration DEFAULT_LIFETIME = Duration.ofMinutes(5);
    /** Shortest lifetime accepted. */
    public static final Duration MIN_LIFETIME = Duration.ofSeconds(10);
    /** Longest lifetime accepted (Unsigned32 seconds would allow more; one day keeps renewal meaningful). */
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

    /** Unconfirmed notifications, default lifetime, whole object (SubscribeCOV). */
    public static CovOptions defaults() {
        return new CovOptions(false, DEFAULT_LIFETIME, null, null);
    }

    public CovOptions confirmed(boolean confirmed) {
        return new CovOptions(confirmed, lifetime, property, covIncrement);
    }

    public CovOptions lifetime(Duration lifetime) {
        return new CovOptions(confirmed, lifetime, property, covIncrement);
    }

    /** Monitor one property with SubscribeCOVProperty. */
    public CovOptions property(PropertyReference property) {
        return new CovOptions(confirmed, lifetime, Objects.requireNonNull(property, "property"), covIncrement);
    }

    /** COV increment for SubscribeCOVProperty (needs {@link #property(PropertyReference)}). */
    public CovOptions covIncrement(float increment) {
        return new CovOptions(confirmed, lifetime, property, increment);
    }

    public boolean isConfirmed() {
        return confirmed;
    }

    public Duration lifetime() {
        return lifetime;
    }

    public Optional<PropertyReference> property() {
        return Optional.ofNullable(property);
    }

    public Optional<Float> covIncrement() {
        return Optional.ofNullable(covIncrement);
    }
}
