package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.Segmentation;

import java.time.Instant;
import java.util.Objects;

/**
 * A device as announced by its I-Am, or as registered statically by the application.
 *
 * @param device         device instance
 * @param address        where the I-Am came from (the originator for a forwarded or routed I-Am)
 * @param maxApduLength  largest APDU the device accepts, in octets
 * @param segmentation   segmentation the device supports
 * @param vendorId       vendor identifier, or -1 for a static registration
 * @param lastSeen       when the I-Am was received or the registration made
 */
public record DiscoveredDevice(DeviceIdentifier device, BACnetAddress address, int maxApduLength,
                               Segmentation segmentation, int vendorId, Instant lastSeen) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException     if {@code device}, {@code address}, {@code segmentation} or {@code lastSeen} is
     *                                  {@code null}
     * @throws IllegalArgumentException if {@code maxApduLength} is less than 50
     */
    public DiscoveredDevice {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(address, "address");
        Objects.requireNonNull(segmentation, "segmentation");
        Objects.requireNonNull(lastSeen, "lastSeen");
        if (maxApduLength < 50) {
            throw new IllegalArgumentException("max APDU length below 50: " + maxApduLength);
        }
    }
}
