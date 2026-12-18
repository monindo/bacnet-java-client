# bacnet-java-client documentation

Start with [Tutorial: read and write a value](tutorials/first-client.md). Use the how-to guides for a task, the
reference pages for exact names and defaults, and the explanation pages to understand the design.

| Type | Page | Purpose |
|---|---|---|
| Tutorial | [tutorials/first-client.md](tutorials/first-client.md) | discover a device, read, write and relinquish a value |
| Tutorial | [tutorials/monitor-a-value.md](tutorials/monitor-a-value.md) | receive COV notifications through `Flow` |
| How-to | [how-to/choose-network-binding.md](how-to/choose-network-binding.md) | bind address, port, broadcast address |
| How-to | [how-to/find-devices.md](how-to/find-devices.md) | discovery, Who-Has, static and routed bindings |
| How-to | [how-to/read-properties.md](how-to/read-properties.md) | ReadProperty, arrays, ReadPropertyMultiple |
| How-to | [how-to/read-many-properties.md](how-to/read-many-properties.md) | large batch reads |
| How-to | [how-to/list-objects.md](how-to/list-objects.md) | the objects of a device |
| How-to | [how-to/export-a-device-to-ede.md](how-to/export-a-device-to-ede.md) | the objects of a device as an EDE file |
| How-to | [how-to/monitor-a-property.md](how-to/monitor-a-property.md) | follow a value with COV or polling |
| How-to | [how-to/call-blocking.md](how-to/call-blocking.md) | wait for a result |
| How-to | [how-to/write-properties.md](how-to/write-properties.md) | priorities, relinquish, WritePropertyMultiple |
| How-to | [how-to/change-lists.md](how-to/change-lists.md) | AddListElement, RemoveListElement |
| How-to | [how-to/send-messages-and-commands.md](how-to/send-messages-and-commands.md) | text messages, vendor services, life safety, write group, device identity, audit |
| How-to | [how-to/subscribe-to-cov.md](how-to/subscribe-to-cov.md) | COV options, back-pressure, overflow policy |
| How-to | [how-to/handle-alarms-and-events.md](how-to/handle-alarms-and-events.md) | event notifications, event information, acknowledgment |
| How-to | [how-to/read-trend-logs.md](how-to/read-trend-logs.md) | ReadRange |
| How-to | [how-to/transfer-files.md](how-to/transfer-files.md) | AtomicReadFile, AtomicWriteFile |
| How-to | [how-to/manage-objects.md](how-to/manage-objects.md) | CreateObject, DeleteObject |
| How-to | [how-to/control-devices.md](how-to/control-devices.md) | DeviceCommunicationControl, ReinitializeDevice, passwords |
| How-to | [how-to/synchronize-time.md](how-to/synchronize-time.md) | TimeSynchronization, UTCTimeSynchronization |
| How-to | [how-to/handle-errors.md](how-to/handle-errors.md) | exceptions, timeouts, cancellation, circuit breaker |
| How-to | [how-to/tune-limits.md](how-to/tune-limits.md) | `ClientLimits` for an installation |
| How-to | [how-to/monitor-the-client.md](how-to/monitor-the-client.md) | diagnostic events, statistics |
| How-to | [how-to/report-a-protocol-anomaly.md](how-to/report-a-protocol-anomaly.md) | log anomaly reports, send one to the maintainers |
| How-to | [how-to/supply-executors.md](how-to/supply-executors.md) | callback executor, scheduler, thread factory |
| How-to | [how-to/manage-a-bbmd.md](how-to/manage-a-bbmd.md) | read the tables of a BBMD, remove a foreign device |
| How-to | [how-to/find-routers-and-remote-devices.md](how-to/find-routers-and-remote-devices.md) | list routers, search one network, ask for the network number |
| How-to | [how-to/use-secure-connect.md](how-to/use-secure-connect.md) | BACnet/SC node |
| How-to | [how-to/share-a-node.md](how-to/share-a-node.md) | give the client a Device identity, or share a node with a server |
| How-to | [bacnet/spring-boot-integration.md](bacnet/spring-boot-integration.md) | wiring in a Spring Boot application |
| Reference | [reference/client-api.md](reference/client-api.md) | every method, record and publisher |
| Reference | [bacnet/configuration.md](bacnet/configuration.md) | builder settings and limits with defaults |
| Reference | [reference/exceptions.md](reference/exceptions.md) | failure types |
| Reference | [reference/value-types.md](reference/value-types.md) | identifiers, values, request and result types |
| Reference | [reference/diagnostic-events.md](reference/diagnostic-events.md) | event kinds, severity, security relevance |
| Reference | [reference/statistics.md](reference/statistics.md) | `StatisticsSnapshot` fields |
| Reference | [reference/secure-connect-settings.md](reference/secure-connect-settings.md) | `SecureConnect` settings |
| Reference | [reference/compatibility.md](reference/compatibility.md) | third-party servers tested, results by area |
| Explanation | [explanation/architecture-and-threads.md](explanation/architecture-and-threads.md) | layers, threads, ownership |
| Explanation | [explanation/requests-and-transactions.md](explanation/requests-and-transactions.md) | matching, timing, queues, breaker, segmentation |
| Explanation | [explanation/device-addressing.md](explanation/device-addressing.md) | cache, static bindings, other networks |
| Explanation | [explanation/cov-subscriptions.md](explanation/cov-subscriptions.md) | lifetime, renewal, matching, back-pressure |
| Explanation | [explanation/security-model.md](explanation/security-model.md) | defaults, forged traffic, passwords |
| Reference | [bacnet/api.md](bacnet/api.md) | API overview with examples |
| Explanation | [bacnet/architecture.md](bacnet/architecture.md) | layers, receive path, threads |

Maintenance: each page describes the current code. Update a page when the public API, a default or a behaviour that
it describes changes. `DocsConsistencyTest` checks that every page is indexed here and that its links resolve.
