# How to subscribe to changes of value

Use this guide to receive COV notifications for an object or for one property, and to control what happens when
your code is slow. For a first walk-through, do [Tutorial: monitor a value with COV](../tutorials/monitor-a-value.md).

## Subscribe to an object

```java
Flow.Publisher<CovNotification> publisher = client.subscribeCov(device, av1);
publisher.subscribe(subscriber);
```

Without options, the client uses SubscribeCOV, unconfirmed notifications and a lifetime of 5 minutes.

Each call to `publisher.subscribe(...)` makes a new subscription in the device. To send the same notifications to
many consumers, subscribe once and distribute them in your code.

## Choose the options

```java
CovOptions options = CovOptions.defaults()
        .confirmed(true)                         // the device waits for an acknowledgment
        .lifetime(Duration.ofMinutes(10));       // 10 s .. 1 day
```

- Use confirmed notifications when a lost notification is a problem. The client acknowledges each one.
- The lifetime is always finite. The client renews the subscription at 80 % of the lifetime. A short lifetime
  makes the device forget a dead client sooner; a long lifetime makes less traffic.

## Subscribe to one property with an increment

Use SubscribeCOVProperty to monitor one property, and optionally to set the COV increment for this subscription:

```java
CovOptions options = CovOptions.defaults()
        .property(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE))
        .covIncrement(0.5f);
Flow.Publisher<CovNotification> publisher = client.subscribeCov(device, av1, options);
```

The increment must be finite and 0 or more. It needs `property(...)`.

## Control the request rate

The subscriber controls the flow with `Subscription.request(n)`. The client keeps the notifications that are not yet
requested in a buffer of `notificationBufferSize` items (256 by default).

To process one notification at a time:

```java
publisher.subscribe(new Flow.Subscriber<>() {
    private Flow.Subscription subscription;
    public void onSubscribe(Flow.Subscription s) { subscription = s; s.request(1); }
    public void onNext(CovNotification n) { handle(n); subscription.request(1); }
    public void onError(Throwable t) { }
    public void onComplete() { }
});
```

## Choose what happens when the buffer is full

Set the overflow policy in `ClientLimits`:

```java
ClientLimits limits = ClientLimits.builder()
        .notificationBufferSize(1024)
        .overflowPolicy(OverflowPolicy.FAIL)
        .build();
```

- `DROP_OLDEST` (default): the client drops the oldest notification, counts it in `covNotificationsDropped`, and
  keeps the subscription.
- `FAIL`: the client calls `onError(BACnetOverloadException)` and cancels the subscription.

## Do not block in `onNext`

`onNext` runs on the callback executor. A blocking call, for example `join()` on another request, stops all other
callbacks of the client. Do the slow work on another executor, or supply a larger callback executor (see
[Supply your own threads](supply-executors.md)).

If `onNext` throws, the client cancels that subscription and raises `CALLBACK_FAILURE`.

## Stop a subscription

Call `cancel()` on the `Flow.Subscription`. The client sends a cancellation to the device (best effort) and releases
the subscription.

## Handle a failed subscription

`onError` receives the first failure to subscribe, for example a `BACnetErrorException` when the object does not
support COV, or a `BACnetOverloadException` when a subscription limit is reached. Renewal failures do not end the
subscription: the client tries again and raises `COV_SUBSCRIPTION` diagnostic events.

## Related

- [Monitor a property, with polling when COV is not available](monitor-a-property.md)
- [COV subscriptions](../explanation/cov-subscriptions.md)
- [Configuration reference](../bacnet/configuration.md)

## Subscribe to many properties with one request

1. Make one `COVSubscriptionSpecification` for each object.
2. Call `subscribeCovMultiple`.

```java
var present = new COVReference(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), Optional.empty(), false);
client.subscribeCovMultiple(device,
        List.of(new COVSubscriptionSpecification(analogValue, List.of(present))), CovOptions.defaults());
```

The device accepts all the references or none. Notifications arrive on the publisher like those of one subscription.
Many devices do not execute this service; use `subscribeCovProperty` for them.
