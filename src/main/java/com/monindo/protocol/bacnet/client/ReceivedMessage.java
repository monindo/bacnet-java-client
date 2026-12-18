package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetAddress;
import java.util.Objects;

/**
 * A service a device sent to the client on its own initiative. The content is one of
 * {@link com.monindo.protocol.bacnet.type.TextMessage}, {@link com.monindo.protocol.bacnet.type.PrivateTransfer},
 * {@link com.monindo.protocol.bacnet.type.WriteGroupRequest}, {@link com.monindo.protocol.bacnet.type.WhoAmIRequest},
 * {@link com.monindo.protocol.bacnet.type.YouAreRequest} or
 * {@link com.monindo.protocol.bacnet.type.AuditNotificationRequest}.
 *
 * <p>The client only reports the message: it changes nothing. The source address is not authenticated on BACnet/IP.
 *
 * @param source    source address of the message
 * @param confirmed {@code true} for a confirmed service (the library acknowledged it)
 * @param content   the decoded parameters
 */
public record ReceivedMessage(BACnetAddress source, boolean confirmed, Object content) {

    /**
     * Checks the components.
     *
     * @throws NullPointerException if {@code source} or {@code content} is {@code null}
     */
    public ReceivedMessage {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(content, "content");
    }
}
