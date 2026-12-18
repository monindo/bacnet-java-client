package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyValue;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * A change-of-value notification delivered to a COV subscriber. Only notifications that match a subscription held by
 * this client, and that come from the device's known address, are delivered.
 *
 * @param device        initiating device
 * @param object        monitored object
 * @param timeRemaining subscription time left, as the device reports it ({@link Duration#ZERO} = indefinite)
 * @param values        the values reported
 * @param confirmed     {@code true} for a ConfirmedCOVNotification (the library acknowledged it)
 */
public record CovNotification(DeviceIdentifier device, ObjectIdentifier object, Duration timeRemaining,
                              List<PropertyValue> values, boolean confirmed) {

    /**
     * Checks the components, and copies the values.
     *
     * @throws NullPointerException if {@code device}, {@code object}, {@code timeRemaining}, {@code values} or a value
     *                              is {@code null}
     */
    public CovNotification {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(timeRemaining, "timeRemaining");
        values = List.copyOf(values);
    }
}
