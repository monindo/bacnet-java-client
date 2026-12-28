package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.internal.DeviceIdentity;
import com.monindo.protocol.bacnet.node.internal.NodeSettings;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.SecureConnect;
import java.time.Duration;

/**
 * Validated client configuration, built by {@code BACnetClient.Builder}. Related settings are grouped in the records of
 * {@link NodeSettings}. Nullable fields: {@code defaultWritePriority} (a write that gives no priority is sent without
 * one), {@code identity} (no Device object), {@code node} (the client builds its own;
 * when present, the socket, timer and executor settings are unused), and {@code secureConnect} (BACnet/IP when absent;
 * when present the socket settings are unused).
 */
public record ClientConfig(NodeSettings.Network network, NodeSettings.Timers timers, NodeSettings.Execution execution,
                           Duration resolveTimeout, Duration deviceCacheTtl, Priority defaultWritePriority,
                           ClientLimits limits, SecureConnect secureConnect, DeviceIdentity identity, BACnetNode node,
                           boolean acceptNonStandardWriteGroup) {
}
