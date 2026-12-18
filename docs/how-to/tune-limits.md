# How to tune the limits

Use this guide to change the bounds of the client for your installation. Every queue, cache and rate in the client
has a bound. The defaults suit a gateway of medium size. The [configuration reference](../bacnet/configuration.md)
lists every limit, its default and its effect.

## Set the limits

1. Start from the defaults with `ClientLimits.builder()`.
2. Change only the limits that you need.
3. Give the result to the client builder.

```java
ClientLimits limits = ClientLimits.builder()
        .maxInFlightPerDevice(4)
        .maxQueuedPerDevice(128)
        .maxCovSubscriptions(5000)
        .maxCovSubscriptionsPerDevice(200)
        .build();
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .limits(limits)
        .anomalyReports(true)
        .build();
```

The builder refuses a value out of range with `IllegalArgumentException`.

## Find which limit you reach

1. Look at the counter `overloadRejections` in `client.statistics()`. It increases each time a bound refuses a request
   or a subscription.
2. Look at the diagnostic events `OVERLOAD` and `RATE_LIMITED`. Their detail names the limit.

## Common changes

| Symptom | Limit to change |
|---|---|
| `BACnetOverloadException` when you send many requests to one device | `maxQueuedPerDevice` (more waiting requests), or send fewer at a time |
| `BACnetOverloadException` when you send many requests to many devices | `maxQueuedTotal`, or send fewer at a time. With a shared node, this limit is fixed |
| A small device answers slowly or aborts under load | decrease `maxInFlightPerDevice` |
| `onError(BACnetOverloadException)` on new COV subscriptions | `maxCovSubscriptions`, `maxCovSubscriptionsPerDevice` |
| `readBatch` or `readObjectList` fails with `BACnetOverloadException` | `maxBatchReferences`, `maxObjectListSize`, `maxConcurrentHelperOperations` |
| `onError(BACnetOverloadException)` on a new monitor | `maxMonitors` |
| `covNotificationsDropped` increases | `notificationBufferSize`, or make the subscriber faster |
| `OVERLOAD` events that say `callback executor refused` | make the callbacks shorter, or supply a larger callback executor |
| Devices missing after a discovery on a large network | `maxIAmPerSecond`, or discover by instance range |
| `eventNotificationsDropped` increases during an alarm burst | `maxEventNotificationsPerSecond` |
| Requests fail at once after a device was offline | `breakerOpenDuration` (shorter), or `breakerThreshold` |
| Large answers fail with an Abort buffer-overflow | `maxSegmentsAccepted` |

## Keep the limits safe

The limits protect the application against a faulty or hostile device. Increase a limit only for a known need, and
keep a bound. Read [Security model](../explanation/security-model.md) before you increase a rate limit.
