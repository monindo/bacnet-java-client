# How to wait for a result

Use this guide when your code runs on its own thread and you want a plain method call that returns the result.

## Wait with a time limit

Give the stage and the longest wait to `Blocking.await`:

```java
BACnetValue value = Blocking.await(client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE),
        Duration.ofSeconds(15));
```

`await` works with every operation of the client that returns a stage.

## Handle the failures

`await` throws the `BACnetException` of the operation. It does not wrap it.

```java
try {
    Blocking.await(client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
            new BACnetValue.Real(21.5f), Priority.of(12)), Duration.ofSeconds(15));
} catch (BACnetTimeoutException e) {
    // no answer: the write may or may not have been executed
} catch (BACnetException e) {
    // refused by the device or by the client
}
```

When the time is over, or your thread is interrupted, `await` cancels the operation. The device may already have
received the request. So, do not assume that a cancelled write did not happen.

## Do not call it from a callback

Do not call `await` in a stage action, in `onNext` or in a diagnostic listener. The callback executor has few
threads, and the result that you wait for may need one of them.

## Related

- [Handle errors and timeouts](handle-errors.md)
- [Architecture and threads](../explanation/architecture-and-threads.md)
