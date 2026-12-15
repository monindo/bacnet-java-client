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
 * One update of {@link BACnetClient#monitor}: a new value, or the failure that prevents reading it. Exactly one of
 * {@code value} and {@code failure} is present.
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
