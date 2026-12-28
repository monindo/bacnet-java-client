# Configuration

## Builder (`BACnetClient.builder()`)

| Setting | Default | Range / notes |
|---|---|---|
| `bindAddress(InetAddress)` / `bindAllInterfaces()` | **none: one is required** | IPv4, or an IPv6 address for BACnet/IPv6 (all interfaces is IPv4); `build()` fails with `IllegalStateException` otherwise. A client bound to one address also receives the broadcasts of that interface, with a fixed port |
| `device(int, String)`, `vendor(int, String)` | none | Device identity of a [client-only application](../how-to/share-a-node.md); without it the client answers no discovery |
| `node(BACnetNode)` | none (the client builds its own) | share a [node](../how-to/share-a-node.md) with a server; excludes the binding, identity, timer and thread settings |
| `port(int)` | 47808 | 0..65535; 0 = ephemeral: unicast answers arrive, but an I-Am sent as a broadcast reaches only port 47808, so discovery can miss devices |
| `broadcastAddress(InetAddress)` | directed broadcast of the bound interface, else 255.255.255.255 | IPv4 |
| `multicastGroup(InetAddress)` | `ff02::bac0` | BACnet/IPv6 only |
| `broadcastPort(int)` | the local port, or 47808 when the local port is ephemeral | 1..65535 |
| `apduTimeout(Duration)` | 3 s | 100 ms..60 s |
| `retries(int)` | 3 | 0..10 |
| `segmentTimeout(Duration)` | the APDU timeout | 100 ms..60 s; wait for the Segment-ACK of a segmented request. The client waits four times this time for the next segment of an answer |
| `resolveTimeout(Duration)` | 3 s | wait for the I-Am of a device being resolved |
| `deviceCacheTtl(Duration)` | 1 h | discovered bindings expire after it |
| `defaultWritePriority(Priority)` | none | 1..16; sent with each write that gives no priority. Without it, the device uses 16 for a commandable property |
| `limits(ClientLimits)` | `ClientLimits.defaults()` | below |
| `callbackExecutor(Executor)` | four library daemon threads, queue of 10000 | not shut down by `close()` when supplied; must not run tasks on the calling thread or block in `execute`; when it rejects, completions use a fallback thread and Flow items are dropped |
| `scheduler(ScheduledExecutorService)` | one library daemon thread | not shut down by `close()` when supplied |
| `threadFactory(ThreadFactory)` | daemon threads named `bacnet-<n>` | used for the receive thread and library executors |
| `diagnosticListener(DiagnosticListener)` | `System.Logger` | |
| `anomalyReports(boolean)` | `false` | log a [report of each protocol anomaly](../how-to/report-a-protocol-anomaly.md); a node setting: refused with `node(..)` |

## Limits (`ClientLimits.builder()`)

| Limit | Default | Effect when reached |
|---|---|---|
| `maxApduLengthAccepted` | 1476 | advertised in requests; one of 50, 128, 206, 480, 1024, 1476 |
| `maxSegmentsAccepted` | 64 | advertised; one of 2, 4, 8, 16, 32, 64; more segments → Abort buffer-overflow |
| reassembly bound | 64 × 1476 = 94464 octets | `maxSegmentsAccepted × maxApduLengthAccepted`; Abort buffer-overflow |
| `windowSize` | 16 | 1..127; actual window = min(proposed, this) |
| `maxInFlightPerDevice` | 8 | further requests wait in the per-device queue |
| `maxQueuedPerDevice` | 64 | `BACnetOverloadException` |
| `maxQueuedTotal` | 4096 | 0..1000000; requests waiting over all devices; `BACnetOverloadException` |
| `maxInFlightTotal` | 512 | further requests wait in their device queue |
| `maxNestingDepth` | 32 | decode error |
| `maxDecodedValues` | 10000 | decode error |
| `maxDeviceCacheEntries` | 10000 | least recently seen discovered entry evicted; static entries never |
| `maxIAmPerSecond` | 200 | further I-Am dropped (`RATE_LIMITED`) |
| `maxEventNotificationsPerSecond` | 100 | further event notifications dropped unanswered (`RATE_LIMITED`, `eventNotificationsDropped`) |
| `maxCovSubscriptions` / `maxCovSubscriptionsPerDevice` | 1000 / 64 | subscriber gets `onError(BACnetOverloadException)` |
| `notificationBufferSize`, `overflowPolicy` | 256, `DROP_OLDEST` | per Flow subscriber |
| `maxConcurrentDiscoveries` | 16 | `BACnetOverloadException` |
| `maxPendingResolutions` | 256 | `BACnetOverloadException` |
| `maxPublisherSubscribers` | 64 | subscriber gets `onError(BACnetOverloadException)` |
| `maxObjectListSize` | 10000 | 1..1000000; `readObjectList` fails with `BACnetOverloadException` |
| `maxBatchReferences` | 10000 | 1..1000000; `readBatch` fails with `BACnetOverloadException` |
| `propertiesPerRequest` | 20 | 1..1000; a batch is split into requests of this size |
| `maxConcurrentBatchChunks` | 2 | 1..255; further requests of one call wait |
| `maxConcurrentHelperOperations` | 64 | 1..10000; `readObjectList` and `readBatch` calls; `BACnetOverloadException` |
| `maxMonitors` | 1000 | 0..1000000; subscriber gets `onError(BACnetOverloadException)` |
| `breakerThreshold`, `breakerOpenDuration` | 5, 30 s | requests to the device fail at once while open; 0 disables |
| `maxDiagnosticEventsPerSecond` | 100 per kind | further events counted in `eventsSuppressed` |

The defaults assume a segmented building-automation network. Tighten the limits for a larger or less trusted network.
[Security model](../explanation/security.md) explains the secure defaults.
