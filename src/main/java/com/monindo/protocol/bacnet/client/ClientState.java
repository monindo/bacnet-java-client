package com.monindo.protocol.bacnet.client;

/**
 * Lifecycle of a {@link BACnetClient}.
 *
 * <pre>
 * NEW --connect()--> CONNECTED --disconnect()--> DISCONNECTED --connect()--> CONNECTED
 *  any state --close()--> CLOSED (terminal)
 * </pre>
 */
public enum ClientState {
    /** Built, socket not opened. */
    NEW,
    /** Socket bound, requests accepted. */
    CONNECTED,
    /** Socket closed; COV subscriptions are kept and renewed after the next {@code connect()}. */
    DISCONNECTED,
    /** Terminal: every resource released, every pending operation failed. */
    CLOSED
}
