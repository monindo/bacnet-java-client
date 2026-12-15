/**
 * BACnet/IP client. Only the client API package is exported; the common module's API comes with it.
 */
module com.monindo.protocol.bacnet.client {
    requires transitive com.monindo.protocol.bacnet.common;

    exports com.monindo.protocol.bacnet.client;
}
