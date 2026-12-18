# How to monitor the client

Use this guide to receive the diagnostic events of the client and to read its counters.

## Receive diagnostic events

Give a listener to the builder:

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .diagnosticListener(event -> {
            System.out.println(event.time() + " " + event.kind() + " " + event.kind().severity()
                    + " " + event.optionalPeer().map(Object::toString).orElse("-") + " " + event.detail());
        })
        .anomalyReports(true)
        .build();
```

Without a listener, the events go to the `System.Logger` named `com.monindo.protocol.bacnet`.

- The listener runs on the callback executor. Keep it short.
- The client limits each event kind to `maxDiagnosticEventsPerSecond` (100 by default). It counts the others in
  `eventsSuppressed`.
- The detail text is bounded and escaped. It never holds a password.

## Send security events to an audit log

`event.kind().securityRelevant()` marks the events that a security log needs (malformed datagrams, address changes,
rate limits, unexpected notifications and others):

```java
.diagnosticListener(event -> {
    if (event.kind().securityRelevant()) {
        securityLog.record(event);
    }
    operationsLog.record(event);
})
```

The [diagnostic events reference](../reference/diagnostic-events.md) lists every kind.

## Read the counters

```java
StatisticsSnapshot s = client.statistics();
System.out.println("requests " + s.requests() + ", timeouts " + s.timeouts()
        + ", in flight " + s.activeTransactions() + ", subscriptions " + s.activeSubscriptions());
```

`statistics()` is cheap. You can call it often, for example from a metrics registry. Expose the counters as
monotonic counters, and the gauges (`activeTransactions`, `queuedRequests`, `activeSubscriptions`, `cachedDevices`)
as gauges. The [statistics reference](../reference/statistics.md) lists every field.

## Check the state

`getState()` gives `NEW`, `CONNECTED`, `DISCONNECTED` or `CLOSED`. `isConnected()` is true only in `CONNECTED`.
Each state change also raises the event `STATE_CHANGED`.
