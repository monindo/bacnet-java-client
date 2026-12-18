package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;

import java.util.Objects;

/**
 * One I-Have answer to a Who-Has: the device that holds the object, the object and its name.
 *
 * @param device     device holding the object
 * @param object     object identifier
 * @param objectName object name ({@code null} when its character set is not decoded)
 * @param address    where the I-Have came from
 */
public record ObjectLocation(DeviceIdentifier device, ObjectIdentifier object, String objectName,
                             BACnetAddress address) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if {@code device}, {@code object} or {@code address} is {@code null}
     */
    public ObjectLocation {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(address, "address");
    }
}
