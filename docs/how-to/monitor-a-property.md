# How to monitor a property

Use this guide to follow one value, whether or not the device supports change-of-value (COV) notifications.

## Subscribe

```java
Flow.Publisher<ValueUpdate> publisher = client.monitor(device, av1,
        PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), MonitorOptions.defaults());
publisher.subscribe(subscriber);
```

Each subscriber gets its own monitor. The subscriber controls the flow with `Subscription.request(n)`.

The client subscribes to COV. When the device does not accept the subscription, the client polls the value every
10 seconds.

## Read the updates

An update has a value or a failure, never both:

```java
public void onNext(ValueUpdate u) {
    u.value().ifPresent(v -> store(v, u.receivedAt()));
    u.failure().ifPresent(f -> markStale(f));
}
```

The client sends an update when the value changes, or when the kind of failure changes. It does not repeat the same
value.

## Choose the options

```java
MonitorOptions options = MonitorOptions.defaults()
        .pollInterval(Duration.ofSeconds(30))                                   // 1 s .. 1 day
        .cov(CovOptions.defaults().confirmed(true).lifetime(Duration.ofMinutes(10)));
```

- To set a COV increment, name the property in the options too:

  ```java
  CovOptions cov = CovOptions.defaults()
          .property(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE))
          .covIncrement(0.5f);
  ```

- To poll only, use `MonitorOptions.defaults().pollOnly()`.

With COV, the client also reads the value once in each subscription lifetime. A silent loss of the subscription then
shows within that time. A shorter lifetime shows it sooner and makes more traffic.

A monitor that changed to polling keeps polling. To try COV again, cancel it and subscribe again.

## Know when it ends

- `onError` receives `BACnetDeviceNotFoundException` or `BACnetClosedException` when the COV subscription cannot
  start for that reason. It receives `BACnetOverloadException` when more than `maxMonitors` (1000) monitors run,
  or when the buffer of the subscriber is full and the overflow policy is `FAIL`.
- After `disconnect()`, you get one update with a failure. The monitor continues after `connect()`.
- `close()` completes the subscriber.
- `cancel()` on the subscription stops the traffic.

## Related

- [Subscribe to changes of value](subscribe-to-cov.md)
- [Wait for a result](call-blocking.md)
