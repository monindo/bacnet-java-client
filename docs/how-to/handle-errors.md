# Handle errors and timeouts

Use this guide to get the cause of a failed request, to react to each failure type, and to set timeouts.

## Unwrap the exception

A failed stage holds a `BACnetException`. Dependent stages and `join()` wrap it in a `CompletionException`. Add a
small helper to your application:

```java
final class Failures {
    static Throwable unwrap(Throwable t) {
        return (t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null
                ? t.getCause() : t;
    }
}
```

## React to each failure type

`BACnetException` is sealed, so a `switch` can cover all types:

```java
client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE).whenComplete((value, failure) -> {
    if (failure == null) {
        use(value);
        return;
    }
    switch (Failures.unwrap(failure)) {
        case BACnetErrorException e -> log("device error " + e.error());
        case BACnetTimeoutException e -> log("no answer after " + e.attempts() + " attempts");
        case BACnetDeviceNotFoundException e -> log("device not found");
        case BACnetOverloadException e -> log("client limit reached, try later");
        case BACnetRejectException e -> log("request rejected");
        case BACnetAbortException e -> log("request aborted");
        case BACnetProtocolException e -> log("invalid answer, or request too large");
        case BACnetTransportException e -> log("socket failed");
        case BACnetClosedException e -> log("client not connected");
        default -> log("unexpected " + failure);
    }
});
```

Use this table to choose the reaction:

| Exception | Try again? | What to do |
|---|---|---|
| `BACnetErrorException` | no | read `error()` (class and code); fix the request or the device configuration |
| `BACnetRejectException`, `BACnetAbortException` | no | the device does not support the request as sent |
| `BACnetTimeoutException` | later | check the device and the network |
| `BACnetDeviceNotFoundException` | later | check the instance; register the device if discovery cannot reach it |
| `BACnetOverloadException` | later | slow down, or increase the limit (see [Tune the limits](tune-limits.md)) |
| `BACnetProtocolException` | no | the answer is invalid, or the request is too large for the device |
| `BACnetTransportException` | after `connect()` | check the network interface |
| `BACnetClosedException` | after `connect()` | the client is disconnected or closed |

## Set the timeouts

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .apduTimeout(Duration.ofSeconds(2))     // 100 ms .. 60 s, default 3 s
        .retries(2)                             // 0 .. 10, default 3
        .segmentTimeout(Duration.ofSeconds(2))  // default: the APDU timeout
        .resolveTimeout(Duration.ofSeconds(3))  // default 3 s
        .anomalyReports(true)
        .build();
```

A request ends at the latest after APDU timeout × (retries + 1). With the defaults, this is 12 seconds. For a
segmented answer, add at most four segment timeouts for each next segment. The resolution of an unknown device can
add the resolve timeout.

## Cancel a request

```java
CompletableFuture<BACnetValue> f = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE)
        .toCompletableFuture();
f.cancel(false);
```

Cancellation releases the transaction in the client. The request can already be in the device. Do not use
cancellation to undo a write.

## Know the circuit breaker

After 5 timeouts in sequence to the same device, the client stops sending to it for 30 seconds. During this time,
requests to that device fail at once with `BACnetOverloadException`, and the diagnostic event `BREAKER` tells you
which device. Change it with `breakerThreshold` and `breakerOpenDuration` in `ClientLimits` (threshold 0 disables
it).

## Related

- [Exceptions reference](../reference/exceptions.md)
- [Requests and transactions](../explanation/requests-and-transactions.md)
