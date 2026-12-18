package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One update of {@link BACnetClient#monitor BACnetClient.monitor}: a new value, or the failure that prevents the
 * client from reading it. Exactly one of {@code value} and {@code failure} is present.
 *
 * @param device     the device
 * @param object     the object
 * @param property   the property
 * @param value      the new value, if the client could read it
 * @param failure    why the client could not read the value, if it could not
 * @param source     where the update comes from
 * @param receivedAt when the client received the value or the failure
 */
public record ValueUpdate(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                          Optional<BACnetValue> value, Optional<BACnetException> failure, Source source,
                          Instant receivedAt) {

    /** Where the update comes from. */
    public enum Source {
        /** A COV notification. */
        COV,
        /** A read by the client. */
        POLL
    }

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code value} and {@code failure} are both present, or both empty
     */
    public ValueUpdate {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(failure, "failure");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(receivedAt, "receivedAt");
        if (value.isPresent() == failure.isPresent()) {
            throw new IllegalArgumentException("exactly one of value and failure");
        }
    }
}
