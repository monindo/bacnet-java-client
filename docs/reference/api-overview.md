# API

The client API is in `com.monindo.protocol.bacnet.client` (`BACnetClient`, `ClientLimits`, `CovOptions`,
`CovNotification`, `DiscoveredDevice`, `StatisticsSnapshot`…); the values, identifiers, exceptions and diagnostics
types it uses come from bacnet-java-common (`com.monindo.protocol.bacnet`, `com.monindo.protocol.bacnet.diagnostics`),
which the client module requires transitively. The code below is compiled by `DocExamplesTest`, so it stays in step
with the API.

## Lifecycle

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .anomalyReports(true)
        .build();                 // state NEW: no socket yet
client.connect();                 // CONNECTED: binds UDP 47808 on that interface
client.disconnect();              // DISCONNECTED: socket closed, pending requests fail with BACnetClosedException
client.connect();                 // again; COV subscriptions are re-established
client.close();                   // CLOSED for good; Flow subscribers complete
```

`BACnetClient` is `AutoCloseable`. `getState()`, `isConnected()` and `statistics()` can be called at any time.

## Requests

Every operation returns a `CompletionStage`. Failures complete it exceptionally with a subclass of the sealed
`BACnetException`:

| Exception | When |
|---|---|
| `BACnetErrorException` | the device answered with an Error PDU; `error()` gives class and code, `firstFailedWrite()` the failed write of WritePropertyMultiple |
| `BACnetRejectException`, `BACnetAbortException` | the device rejected or aborted the request |
| `BACnetTimeoutException` | no answer after the retries; `attempts()` |
| `BACnetDeviceNotFoundException` | no I-Am for the device within the resolve timeout |
| `BACnetOverloadException` | a client limit was reached (queue, breaker, subscribers…) |
| `BACnetProtocolException` | the answer was malformed or did not match the request; the request did not fit in the device's max APDU |
| `BACnetTransportException` | the socket failed |
| `BACnetClosedException` | the client is not connected |

Cancelling the returned future (`toCompletableFuture().cancel(…)`) releases the transaction.

```java
DeviceIdentifier device = DeviceIdentifier.of(1001);
ObjectIdentifier av1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

BACnetValue pv = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE).toCompletableFuture().join();

List<PropertyResult> results = client.readPropertyMultiple(device, List.of(
        ReadAccessSpecification.of(av1, PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.OBJECT_NAME)))
        .toCompletableFuture().join();

client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
        new BACnetValue.Real(21.5f), Priority.of(12)).toCompletableFuture().join();
client.relinquish(device, av1, PropertyIdentifier.PRESENT_VALUE, Priority.of(12)).toCompletableFuture().join();
```

A write without a priority is sent without one, unless `defaultWritePriority` is set. The device then writes a commandable
property at priority 16. The library never writes at priority 1 on its own.

## Helpers

`Blocking.await(stage, timeout)` waits for any stage. `readObjectList` lists the objects of a device, `readBatch`
reads many properties, and `monitor` follows one value with COV or polling.

```java
List<ObjectIdentifier> objects = Blocking.await(client.readObjectList(device), Duration.ofSeconds(60));
Flow.Publisher<ValueUpdate> updates = client.monitor(device, av1,
        PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), MonitorOptions.defaults());
```

See [List objects](../how-to/list-objects.md), [Read many properties](../how-to/read-many-properties.md) and
[Monitor a property](../how-to/monitor-a-property.md).

## Device management

```java
char[] password = vault.devicePassword(device);              // 1..20 characters; clear text on the wire
try {
    client.deviceCommunicationControl(device, CommunicationState.INITIATION_DISABLED, Duration.ofMinutes(30),
            password).toCompletableFuture().join();
    client.reinitializeDevice(device, ReinitializedState.WARMSTART, password).toCompletableFuture().join();
} finally {
    java.util.Arrays.fill(password, '\0');                     // the library copied it: the array is yours
}
```

- `CommunicationState` and `ReinitializedState` come from bacnet-java-common (the server reports the same values).
- The duration is 1..65535 whole minutes, or `null` for "until enabled again"; it must be `null` with `ENABLED`.
  `DISABLED` is deprecated from protocol revision 20: a newer device refuses it.
- A wrong password fails the stage with `BACnetErrorException` (security / password-failure). Neither the password
  nor any part of it appears in exceptions or diagnostic events.
- The library overwrites its copy of the password when the request is encoded. It overwrites the encoded request
  (parameters and the datagram kept for retries) when the request ends, whatever the outcome. The transport sends
  through a buffer of its own, overwritten after each datagram, so the JDK keeps no copy in a temporary buffer.
- Time synchronisation: `timeSynchronization(device, LocalDateTime)` and `utcTimeSynchronization(device, Instant)`
  send to one device (resolved first if needed); `broadcastTimeSynchronization` and
  `broadcastUtcTimeSynchronization` send to the local network. Both services are unconfirmed: the stage completes
  once the datagram is sent, and whether the device sets its clock is not reported. Years 1900..2154; the time is
  sent to the hundredth of a second. The library never sends one on its own.

## Trend data, files, objects, alarms and events

All are confirmed services sent only when the application calls them; codecs in bacnet-java-common
(bacnet-java-common codecs), value types in its exported package.

- `readRange(device, object, property, range)`: `RangeSpec.all()`, `ByPosition(index, count)`,
  `BySequenceNumber(seq, count)` or `ByTime(date, time, count)`; `count` is -32768..32767, not 0 (negative reads
  backwards). The `ReadRangeResult` keeps the result flags, the declared item count, the optional first sequence
  number and the item data as decoded elements: one log record is several tagged elements, some optional, so the
  application that knows the property splits them. An ACK that does not echo the object and property, or whose
  item count exceeds the elements sent, fails the stage with `BACnetProtocolException`.
- `atomicReadFile(device, file, start, count)` / `atomicReadFileRecords(...)`: stream or record access; the answer
  must use the access method requested. `atomicWriteFile(device, file, start, data)` /
  `atomicWriteFileRecords(device, file, start, records)` return where the device wrote (start -1 appends). Data are
  copied. A request larger than the device's APDU is sent in segments when the device's I-Am announces that it
  receives them (segmented-receive or segmented-both), up to `maxSegmentsAccepted` segments; otherwise, or beyond
  that, it fails with `BACnetProtocolException` before anything is sent. A device bound with `registerDevice` has
  unknown segmentation and keeps the one-APDU limit.
- `createObject(device, ObjectType, initialValues)` (the device picks the instance) or
  `createObject(device, ObjectIdentifier, initialValues)` return the new identifier, checked against the request.
  A refused initial value gives a `BACnetErrorException` whose `firstFailedElement()` is its 1-based position.
  `deleteObject(device, object)`: a device refuses to delete its Device object (object /
  object-deletion-not-permitted).
- `getEventInformation(device)` returns one page (`EventInformation`); when `moreEvents()` is set, call
  `getEventInformation(device, lastObject)` for the next page. The client does not loop on its own.
  `getAlarmSummary(device)` (deprecated by the standard, kept for older devices),
  `getEnrollmentSummary(device, EnrollmentFilter.all().with…(...))`, and
  `acknowledgeAlarm(device, processId, object, state, timeStamp, source, timeOfAcknowledgment)`.

```java
EventInformation page = client.getEventInformation(device).toCompletableFuture().join();
for (EventSummary s : page.summaries()) {
    if (!s.acknowledgedTransitions().toOffnormal() && !EventState.NORMAL.equals(s.eventState())) {
        client.acknowledgeAlarm(device, 1, s.object(), s.eventState(), s.eventTimeStamps().get(0),
                "operator", new TimeStamp.OfSequenceNumber(0)).toCompletableFuture().join();
    }
}
```

### Event notifications

`eventNotifications()` is a hot publisher of the ConfirmedEventNotification and UnconfirmedEventNotification
messages that devices send to this client. Which devices send them is set in the devices (the Recipient_List of a
Notification Class object names this client's address or device), not by the library.

```java
client.eventNotifications().subscribe(new Flow.Subscriber<>() {
    public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
    public void onNext(EventNotification n) {
        System.out.println(n.eventObject() + " " + n.fromState() + " -> " + n.toState());
    }
    public void onError(Throwable t) { }
    public void onComplete() { }
});
```

- The client accepts notifications only while the publisher has a subscriber. A confirmed notification is
  acknowledged once it has been handed to the subscribers; with no subscriber it is rejected (unrecognized service),
  so the device knows it was not delivered. Unconfirmed ones are ignored when nobody listens.
- Intake is limited to `ClientLimits.maxEventNotificationsPerSecond()` (100 by default). The excess is dropped
  unanswered and counted in `eventNotificationsDropped`, and a confirmed notification is then retried by the device.
- `eventValues()` holds the `event-values` parameter decoded generically: constructed values keep their context tags
  (for example `Constructed(5, [Constructed(0, [Real 150.0]), ...])` for an out-of-range event). The client does not
  name the fields of each event type.
- Notifications are not authenticated on BACnet/IP: any host that reaches the port can send one. Before acting on
  an alarm, confirm it with `getEventInformation`.

## Devices

The client resolves a device instance to an address with a Who-Is limited to that instance, and caches the answer
(TTL `deviceCacheTtl`). `discover(window)` and `discover(low, high, window)` collect I-Am answers for a time window;
`discoveredDevices()` publishes every I-Am received. `registerDevice(device, address, maxApdu)` adds a static binding
that no I-Am can change (a contradicting I-Am raises `STATIC_BINDING_CONTRADICTED`).

## COV

```java
Flow.Publisher<CovNotification> publisher = client.subscribeCov(device, av1,
        CovOptions.defaults().confirmed(true).lifetime(Duration.ofMinutes(10)));
publisher.subscribe(new Flow.Subscriber<>() {
    public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
    public void onNext(CovNotification n) { System.out.println(n.values()); }
    public void onError(Throwable t) { }
    public void onComplete() { }
});
```

Each subscriber gets its own BACnet subscription. Its buffer holds `notificationBufferSize` items; when full,
`OverflowPolicy.DROP_OLDEST` drops the oldest (counted in `covNotificationsDropped`), `FAIL` ends the subscription
with `BACnetOverloadException`. A subscriber that throws is cancelled and reported (`CALLBACK_FAILURE`). When the
callback executor refuses a signal, the items due are dropped and counted in `covNotificationsDropped`.

## Diagnostics

`diagnosticListener(event -> …)` receives `DiagnosticEvent`s (time, kind, severity, peer, detail). Without a
listener, events go to `System.Logger` "com.monindo.protocol.bacnet". Event details are bounded and escaped; each kind
is rate-limited (`maxDiagnosticEventsPerSecond`). `statistics()` returns a `StatisticsSnapshot` of counters.
