package com.monindo.protocol.bacnet.client;

/** What a bounded notification buffer does when the subscriber does not keep up. */
public enum OverflowPolicy {
    /** Drop the oldest buffered notification and count it. The subscription stays active. */
    DROP_OLDEST,
    /** Fail the subscription with {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException} and cancel it. */
    FAIL
}
