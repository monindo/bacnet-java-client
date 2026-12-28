# Client API reference

Package `com.monindo.protocol.bacnet.client`, module `com.monindo.protocol.bacnet.client`. The module requires
`com.monindo.protocol.bacnet.common` transitively: the value, identifier and exception types come from the package
`com.monindo.protocol.bacnet`.

Every operation that returns a `CompletionStage` is asynchronous. The stage completes once, on the callback
executor (on a library fallback thread when the executor refuses it), within APDU timeout × (retries + 1), plus at most four segment timeouts for each next segment of a segmented answer. A failed stage holds
a [`BACnetException`](exceptions.md). Arguments out of range throw `IllegalArgumentException` at once.

## Types in the package

| Type | Kind | Purpose |
|---|---|---|
| `BACnetClient` | interface | the client; `AutoCloseable` |
| `BACnetClient.Builder` | class | makes a client; see [configuration](configuration.md) |
| `ClientLimits` | class | bounds of queues, caches and rates; built with `ClientLimits.builder()` |
| `ClientState` | enum | `NEW`, `CONNECTED`, `DISCONNECTED`, `CLOSED` |
| `CovOptions` | class | options of a COV subscription |
| `CovNotification` | record | one COV notification |
| `Blocking` | class | wait for a stage with a time limit |
| `EdeCollector` | class | The EDE set of a device |
| `MonitorOptions` | class | options of `monitor` |
| `ValueUpdate` | record | one update of `monitor` |
| `EventNotification` | record | one event notification |
| `DiscoveredDevice` | record | a device binding from an I-Am or a registration |
| `ObjectLocation` | record | one I-Have answer |
| `OverflowPolicy` | enum | `DROP_OLDEST`, `FAIL` |
| `StatisticsSnapshot` | record | counters and gauges; see [statistics](statistics.md) |

## Lifecycle

| Method | Effect |
|---|---|
| `static Builder builder()` | a new builder |
| `void connect()` | binds the socket (or connects to the BACnet/SC hub); `NEW` or `DISCONNECTED` → `CONNECTED`. Idempotent while connected. Throws `BACnetTransportException`; `IllegalStateException` when closed |
| `void disconnect()` | closes the socket; pending requests fail with `BACnetClosedException`; COV subscriptions are kept. Idempotent |
| `void close()` | releases every resource; terminal. Idempotent. Does not shut down executors of the application |
| `boolean isConnected()` | true in `CONNECTED` |
| `ClientState getState()` | the current state |
| `StatisticsSnapshot statistics()` | counters since the client was built |

```
NEW --connect()--> CONNECTED --disconnect()--> DISCONNECTED --connect()--> CONNECTED
any state --close()--> CLOSED
```

## Discovery and addressing

| Method | Result | Service |
|---|---|---|
| `discover(Duration window)` | `CompletionStage<List<DiscoveredDevice>>` | Who-Is (global), I-Am answers collected for `window` |
| `discover(int low, int high, Duration window)` | `CompletionStage<List<DiscoveredDevice>>` | Who-Is for instances `low..high` |
| `whoHas(ObjectIdentifier object, Duration window)` | `CompletionStage<List<ObjectLocation>>` | Who-Has by identifier |
| `whoHas(String objectName, Duration window)` | `CompletionStage<List<ObjectLocation>>` | Who-Has by name |
| `discoveredDevices()` | `Flow.Publisher<DiscoveredDevice>` | hot: every I-Am accepted |
| `knownDevice(DeviceIdentifier)` | `Optional<DiscoveredDevice>` | cache lookup, no traffic |
| `resolve(DeviceIdentifier)` | `CompletionStage<DiscoveredDevice>` | cache, else Who-Is for the instance; fails with `BACnetDeviceNotFoundException` |
| `registerDevice(DeviceIdentifier, BACnetAddress, int maxApduLength)` | `void` | static binding; `maxApduLength` is 50, 128, 206, 480, 1024 or 1476 |
| `registerDevice(DeviceIdentifier, BACnetAddress)` | `void` | static binding with 1476 |
| `forgetDevice(DeviceIdentifier)` | `void` | removes a static or discovered binding |

## Property services

| Method | Result | Service |
|---|---|---|
| `readProperty(device, object, PropertyReference)` | `CompletionStage<BACnetValue>` | ReadProperty; a whole array or list gives `BACnetValue.ValueList` |
| `readProperty(device, object, PropertyIdentifier)` | `CompletionStage<BACnetValue>` | ReadProperty of a whole property |
| `readPropertyMultiple(device, List<ReadAccessSpecification>)` | `CompletionStage<List<PropertyResult>>` | ReadPropertyMultiple; results in request order, each with a value or an error |
| `writeProperty(device, object, PropertyReference, BACnetValue, Priority)` | `CompletionStage<Void>` | WriteProperty at a priority |
| `writeProperty(device, object, PropertyReference, BACnetValue)` | `CompletionStage<Void>` | WriteProperty without a priority, or at the default priority of the client if it has one |
| `relinquish(device, object, PropertyIdentifier, Priority)` | `CompletionStage<Void>` | WriteProperty of NULL at the priority; the priority is required |
| `writePropertyMultiple(device, List<WriteAccessSpecification>)` | `CompletionStage<Void>` | WritePropertyMultiple; failure gives `firstFailedWrite()` |
| `readRange(device, object, PropertyReference, RangeSpec)` | `CompletionStage<ReadRangeResult>` | ReadRange |

## Helpers

| Method | Result | Behaviour |
|---|---|---|
| `Blocking.await(stage, Duration timeout)` | the result of the stage | static; throws the `BACnetException` of the stage, `BACnetTimeoutException` (0 attempts) after `timeout`, `InterruptedException`; cancels the stage in the last two cases; `timeout` is positive |
| `readObjectList(device)` | `CompletionStage<List<ObjectIdentifier>>` | ReadProperty of `Object_List`, element by element when the whole list is too large; order kept, duplicates removed; at most `maxObjectListSize` elements |
| `readBatch(device, List<ReadAccessSpecification>)` | `CompletionStage<List<PropertyResult>>` | several ReadPropertyMultiple or ReadProperty requests; one result for each property, in request order; all or nothing; not `ALL`, `REQUIRED`, `OPTIONAL`; at most `maxBatchReferences` properties |
| `monitor(device, object, PropertyReference, MonitorOptions)` | `Flow.Publisher<ValueUpdate>` | cold: COV for each subscriber, polling when COV is refused; see below |
| `EdeCollector.collect(client, device, maxPoints)` | `CompletionStage<EdeSet>` | static; `readObjectList`, then `readBatch` for 32 objects at a time (ReadProperty when the device has no ReadPropertyMultiple); one point per object, with state texts, units and object types; more than `maxPoints` objects fails with `BACnetOverloadException`; read-only, never subscribes ([how-to](../how-to/export-a-device-to-ede.md)) |

`readObjectList` and `readBatch` share the bound `maxConcurrentHelperOperations`. Each call runs at most
`maxConcurrentBatchChunks` requests at a time. These operations make several requests, so they can take much longer
than one APDU timeout.

### `MonitorOptions`

| Method | Default | Range |
|---|---|---|
| `MonitorOptions.defaults()` | poll 10 s, COV unconfirmed, lifetime 5 min | |
| `pollInterval(Duration)` | `DEFAULT_POLL_INTERVAL` = 10 s | `MIN_POLL_INTERVAL` = 1 s .. `MAX_POLL_INTERVAL` = 1 day |
| `cov(CovOptions)` | `CovOptions.defaults()` | `property(...)`, if set, is the monitored property |
| `pollOnly()` | COV first | |

The client uses SubscribeCOV for `Present_Value` without increment, else SubscribeCOVProperty.

### `ValueUpdate`

| Component | Type | Meaning |
|---|---|---|
| `device` | `DeviceIdentifier` | monitored device |
| `object` | `ObjectIdentifier` | monitored object |
| `property` | `PropertyReference` | monitored property |
| `value` | `Optional<BACnetValue>` | the new value |
| `failure` | `Optional<BACnetException>` | why the value cannot be read; exactly one of `value` and `failure` is present |
| `source` | `ValueUpdate.Source` | `COV` or `POLL` |
| `receivedAt` | `Instant` | when the client got it |

## File access

| Method | Result | Service |
|---|---|---|
| `atomicReadFile(device, file, long startPosition, long count)` | `CompletionStage<FileStreamResult>` | AtomicReadFile, stream access; `count` 0..4294967295 |
| `atomicReadFileRecords(device, file, long startRecord, long count)` | `CompletionStage<FileRecordResult>` | AtomicReadFile, record access |
| `atomicWriteFile(device, file, long startPosition, byte[] data)` | `CompletionStage<Long>` | AtomicWriteFile, stream access; -1 appends; data copied |
| `atomicWriteFileRecords(device, file, long startRecord, List<byte[]> records)` | `CompletionStage<Long>` | AtomicWriteFile, record access; -1 appends; records copied |

`file` must be a File object, else `IllegalArgumentException`.

## Object management

| Method | Result | Service |
|---|---|---|
| `createObject(device, ObjectType, List<PropertyValue>)` | `CompletionStage<ObjectIdentifier>` | CreateObject; the device chooses the instance |
| `createObject(device, ObjectIdentifier, List<PropertyValue>)` | `CompletionStage<ObjectIdentifier>` | CreateObject with an identifier |
| `deleteObject(device, ObjectIdentifier)` | `CompletionStage<Void>` | DeleteObject |

A refused initial value gives `BACnetErrorException.firstFailedElement()`, starting at 1.

## Alarms and events

| Method | Result | Service |
|---|---|---|
| `eventNotifications()` | `Flow.Publisher<EventNotification>` | hot: ConfirmedEventNotification and UnconfirmedEventNotification; accepted only while subscribed |
| `getEventInformation(device)` | `CompletionStage<EventInformation>` | GetEventInformation, first page |
| `getEventInformation(device, ObjectIdentifier lastReceived)` | `CompletionStage<EventInformation>` | next page; `null` for the first page |
| `getAlarmSummary(device)` | `CompletionStage<List<AlarmSummary>>` | GetAlarmSummary (deprecated by the standard) |
| `getEnrollmentSummary(device, EnrollmentFilter)` | `CompletionStage<List<EnrollmentSummary>>` | GetEnrollmentSummary |
| `acknowledgeAlarm(device, long processId, ObjectIdentifier eventObject, EventState stateAcknowledged, TimeStamp timeStamp, String source, TimeStamp timeOfAcknowledgment)` | `CompletionStage<Void>` | AcknowledgeAlarm; `processId` 0..4294967295 |

## Device management

| Method | Result | Service |
|---|---|---|
| `deviceCommunicationControl(device, CommunicationState, Duration, char[] password)` | `CompletionStage<Void>` | DeviceCommunicationControl; duration 1..65535 whole minutes or `null` (must be `null` with `ENABLED`); password 1..20 characters or `null` |
| `deviceCommunicationControl(device, CommunicationState)` | `CompletionStage<Void>` | without duration and password |
| `reinitializeDevice(device, ReinitializedState, char[] password)` | `CompletionStage<Void>` | ReinitializeDevice; completes before the restart |
| `timeSynchronization(device, LocalDateTime)` | `CompletionStage<Void>` | TimeSynchronization to one device; completes when sent |
| `utcTimeSynchronization(device, Instant)` | `CompletionStage<Void>` | UTCTimeSynchronization to one device |
| `broadcastTimeSynchronization(LocalDateTime)` | `CompletionStage<Void>` | TimeSynchronization broadcast |
| `broadcastUtcTimeSynchronization(Instant)` | `CompletionStage<Void>` | UTCTimeSynchronization broadcast |

Passwords are copied; the caller clears its own array. Years are 1900..2154.

## COV

| Method | Result | Service |
|---|---|---|
| `subscribeCov(device, object, CovOptions)` | `Flow.Publisher<CovNotification>` | cold: one SubscribeCOV (or SubscribeCOVProperty) for each Flow subscriber |
| `subscribeCov(device, object)` | `Flow.Publisher<CovNotification>` | with `CovOptions.defaults()` |

### `CovOptions`

| Method | Default | Range |
|---|---|---|
| `CovOptions.defaults()` | unconfirmed, 5 min, whole object | |
| `confirmed(boolean)` | `false` | |
| `lifetime(Duration)` | `DEFAULT_LIFETIME` = 5 min | `MIN_LIFETIME` = 10 s .. `MAX_LIFETIME` = 1 day |
| `property(PropertyReference)` | none (SubscribeCOV) | set: SubscribeCOVProperty |
| `covIncrement(float)` | none | finite, ≥ 0; needs `property(...)` |

`CovOptions` is immutable: each method returns a new instance.

## Records

### `DiscoveredDevice`

| Component | Type | Meaning |
|---|---|---|
| `device` | `DeviceIdentifier` | device instance |
| `address` | `BACnetAddress` | source of the I-Am (the originator for a forwarded or routed I-Am) |
| `maxApduLength` | `int` | largest APDU the device accepts, ≥ 50 |
| `segmentation` | `Segmentation` | `BOTH`, `TRANSMIT`, `RECEIVE`, `NONE`, `UNKNOWN` (static registration) |
| `vendorId` | `int` | vendor identifier; -1 for a static registration |
| `lastSeen` | `Instant` | when the I-Am arrived or the registration was made |

### `ObjectLocation`

| Component | Type | Meaning |
|---|---|---|
| `device` | `DeviceIdentifier` | device that holds the object |
| `object` | `ObjectIdentifier` | object identifier |
| `objectName` | `String` | object name; `null` when the character set is not decoded |
| `address` | `BACnetAddress` | source of the I-Have |

### `CovNotification`

| Component | Type | Meaning |
|---|---|---|
| `device` | `DeviceIdentifier` | initiating device |
| `object` | `ObjectIdentifier` | monitored object |
| `timeRemaining` | `Duration` | subscription time left as the device reports it; `ZERO` = indefinite |
| `values` | `List<PropertyValue>` | the reported values |
| `confirmed` | `boolean` | true for a ConfirmedCOVNotification (the client acknowledged it) |

### `EventNotification`

| Component | Type | Meaning |
|---|---|---|
| `source` | `BACnetAddress` | where the notification came from |
| `confirmed` | `boolean` | true for a ConfirmedEventNotification (the client acknowledged it) |
| `processIdentifier` | `long` | process identifier configured in the device |
| `initiatingDevice` | `DeviceIdentifier` | device that made the notification |
| `eventObject` | `ObjectIdentifier` | object whose event state changed |
| `timeStamp` | `TimeStamp` | time of the transition |
| `notificationClass` | `long` | notification class |
| `priority` | `int` | 0..255, 0 is the highest |
| `eventType` | `EventType` | event algorithm |
| `messageText` | `String` | message text, or `null` |
| `notifyType` | `NotifyType` | alarm, event or acknowledgment notification |
| `ackRequired` | `Boolean` | whether the transition needs an acknowledgment, or `null` |
| `fromState` | `EventState` | previous event state, or `null` |
| `toState` | `EventState` | new event state |
| `eventValues` | `List<BACnetValue>` | event values decoded generically; empty when absent |

## Publishers

| Publisher | Kind | Buffer and overflow |
|---|---|---|
| `discoveredDevices()` | hot | `notificationBufferSize`, `overflowPolicy` |
| `eventNotifications()` | hot | `notificationBufferSize`, `overflowPolicy`; intake limited by `maxEventNotificationsPerSecond` |
| `subscribeCov(...)` | cold | `notificationBufferSize`, `overflowPolicy` |
| `monitor(...)` | cold | `notificationBufferSize`, `overflowPolicy`; at most `maxMonitors` subscribers |

The hot publishers accept at most `maxPublisherSubscribers` subscribers; a further subscriber gets
`onError(BACnetOverloadException)`. Signals to one subscriber are serialized. A subscriber that throws is cancelled
and reported as `CALLBACK_FAILURE`. `close()` completes all subscribers. When the callback executor refuses a signal,
the items due are dropped and counted; `onSubscribe`, `onError` and `onComplete` run on a library fallback thread.

## BBMD management

| Method | Result |
|---|---|
| `readBroadcastDistributionTable(bbmd)` | `List<BroadcastDistributionEntry>`: `address`, `mask` |
| `writeBroadcastDistributionTable(bbmd, table)` | nothing; BBMDs of protocol revision 17 and later refuse |
| `readForeignDeviceTable(bbmd)` | `List<ForeignDeviceEntry>`: `address`, `timeToLive`, `remaining` |
| `deleteForeignDeviceEntry(bbmd, entry)` | nothing |

## Lists, messages and commands

| Method | Result |
|---|---|
| `addListElement`, `removeListElement` | `CompletionStage<Void>` |
| `subscribeCovMultiple` | `Flow.Publisher<CovNotification>` |
| `receivedMessages` | `Flow.Publisher<ReceivedMessage>` |
| `privateTransfer` | `CompletionStage<PrivateTransfer>` |
| `sendPrivateTransfer`, `textMessage`, `sendTextMessage`, `lifeSafetyOperation` | `CompletionStage<Void>` |
| `writeGroup`, `broadcastWriteGroup`, `broadcastWhoAmI`, `broadcastYouAre` | `CompletionStage<Void>` |
| `auditNotification`, `sendAuditNotification` | `CompletionStage<Void>` |
| `auditLogQuery` | `CompletionStage<AuditLogQueryAck>` |
| `authRequest` | `CompletionStage<AuthResponse>` |
| `readProperty(..., Datatype<T>)` | `CompletionStage<T>` |
| `writeProperty(..., Datatype<T>, T, Priority)` | `CompletionStage<Void>` |

`ReceivedMessage` has `source`, `confirmed` and `content`.
