# Documentation of bacnet-java-client

Start with [Read and write a value](tutorials/first-client.md). Then use the how-to guides for a task, the reference
for exact names and defaults, and the explanation to understand the design.

## Tutorials

| Page | Content |
|---|---|
| [Read and write a value](tutorials/first-client.md) | Discover a device, read, write and relinquish a value |
| [Monitor a value with COV](tutorials/monitor-a-value.md) | Receive COV notifications through `Flow` |

## How-to guides

| Page | Content |
|---|---|
| [Choose the network binding](how-to/choose-network-binding.md) | Bind address, port, broadcast address |
| [Find and address devices](how-to/find-devices.md) | Discovery, Who-Has, static and routed bindings |
| [Read properties](how-to/read-properties.md) | ReadProperty, arrays, ReadPropertyMultiple |
| [Read a large number of properties](how-to/read-many-properties.md) | Large batch reads |
| [List the objects of a device](how-to/list-objects.md) | The objects of a device |
| [Export a device to an EDE set](how-to/export-a-device-to-ede.md) | The objects of a device as an EDE file |
| [Monitor a property](how-to/monitor-a-property.md) | Follow a value with COV or polling |
| [Wait for a result](how-to/call-blocking.md) | Wait for a result |
| [Write properties](how-to/write-properties.md) | Priorities, relinquish, WritePropertyMultiple |
| [Add and remove list elements](how-to/change-lists.md) | AddListElement, RemoveListElement |
| [Send messages and commands](how-to/send-messages-and-commands.md) | Text messages, vendor services, life safety, write group, device identity, audit |
| [Subscribe to changes of value](how-to/subscribe-to-cov.md) | COV options, back-pressure, overflow policy |
| [Handle alarms and events](how-to/handle-alarms-and-events.md) | Event notifications, event information, acknowledgment |
| [Read trend logs](how-to/read-trend-logs.md) | ReadRange |
| [Read and write files](how-to/transfer-files.md) | AtomicReadFile, AtomicWriteFile |
| [Create and delete objects](how-to/manage-objects.md) | CreateObject, DeleteObject |
| [Control and restart devices](how-to/control-devices.md) | DeviceCommunicationControl, ReinitializeDevice, passwords |
| [Synchronize the time of devices](how-to/synchronize-time.md) | TimeSynchronization, UTCTimeSynchronization |
| [Handle errors and timeouts](how-to/handle-errors.md) | Exceptions, timeouts, cancellation, circuit breaker |
| [Tune the limits](how-to/tune-limits.md) | `ClientLimits` for an installation |
| [Monitor the client](how-to/monitor-the-client.md) | Diagnostic events, statistics |
| [Report a protocol anomaly](how-to/report-a-protocol-anomaly.md) | Log anomaly reports, send one to the maintainers |
| [Supply your own threads](how-to/supply-executors.md) | Callback executor, scheduler, thread factory |
| [Manage a BBMD](how-to/manage-a-bbmd.md) | Read the tables of a BBMD, remove a foreign device |
| [Find routers and remote devices](how-to/find-routers-and-remote-devices.md) | List routers, search one network, ask for the network number |
| [Connect over BACnet/SC](how-to/use-secure-connect.md) | BACnet/SC node |
| [Give the client a Device identity or a shared node](how-to/share-a-node.md) | Give the client a Device identity, or share a node with a server |
| [Use the client in a Spring application](how-to/use-in-spring.md) | Wiring in a Spring Boot application |

## Reference

| Page | Content |
|---|---|
| [Client API reference](reference/client-api.md) | Every method, record and publisher |
| [Configuration](reference/configuration.md) | Builder settings and limits with defaults |
| [Exceptions reference](reference/exceptions.md) | Failure types |
| [Value types reference](reference/value-types.md) | Identifiers, values, request and result types |
| [Diagnostic events reference](reference/diagnostic-events.md) | Event kinds, severity, security relevance |
| [Statistics reference](reference/statistics.md) | `StatisticsSnapshot` fields |
| [BACnet/SC settings reference](reference/secure-connect-settings.md) | `SecureConnect` settings |
| [Compatibility](reference/compatibility.md) | Third-party servers tested, results by area |
| [API](reference/api-overview.md) | API overview with examples |

## Explanation

| Page | Content |
|---|---|
| [Architecture and threads](explanation/architecture-and-threads.md) | Layers, threads, ownership |
| [Requests and transactions](explanation/requests-and-transactions.md) | Matching, timing, queues, breaker, segmentation |
| [Device addressing](explanation/device-addressing.md) | Cache, static bindings, other networks |
| [COV subscriptions](explanation/cov-subscriptions.md) | Lifetime, renewal, matching, back-pressure |
| [Security model](explanation/security.md) | Defaults, forged traffic, passwords |
| [Architecture](explanation/architecture.md) | Layers, receive path, threads |

## Maintenance

Each page describes the current code. Update a page when the public API, a default or a behaviour that it describes
changes. `DocsConsistencyTest` checks that every page is in this index and that its links resolve.
