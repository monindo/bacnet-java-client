package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.internal.DeviceIdentity;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticListener;
import java.net.InetAddress;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;

/**
 * Validated client configuration, built by {@code BACnetClient.Builder}. Nullable fields: {@code bindAddress} (every
 * interface), {@code broadcastAddress} (derived), executors, thread factory and listener (library defaults),
 * {@code identity} (no Device object), {@code node} (the client builds its own; when present, the socket, timer and
 * executor fields are unused), and
 * {@code secureConnect} (BACnet/IP when absent; when present the bind and broadcast fields are unused).
 */
public record ClientConfig(InetAddress bindAddress, int port, InetAddress broadcastAddress, int broadcastPort,
                           Duration apduTimeout,
                           int retries, Duration segmentTimeout, Duration resolveTimeout, Duration deviceCacheTtl,
                           Priority defaultWritePriority, ClientLimits limits, Executor callbackExecutor,
                           ScheduledExecutorService scheduler, ThreadFactory threadFactory,
                           DiagnosticListener diagnosticListener, SecureConnect secureConnect, DeviceIdentity identity,
                           BACnetNode node, boolean acceptNonStandardWriteGroup, boolean anomalyReports) {
}
