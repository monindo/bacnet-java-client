# How to write properties

Use this guide to write a value, to choose the priority, to write many values in one request, and to remove a
command.

> **Caution:** a write changes the operation of the device. Write only to objects that your application owns.

## Write at an explicit priority

For a commandable property (Present_Value of an output or a value object), always give the priority:

```java
client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
        new BACnetValue.Real(21.5f), Priority.of(12)).toCompletableFuture().join();
```

Priorities go from 1 (highest) to 16 (lowest). Priority 1 and 2 are for life safety. The library never writes at
priority 1 by itself.

## Write at the default priority

Without a priority, the client uses its default priority:

```java
client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.DESCRIPTION),
        BACnetValue.CharacterString.of("Zone 3 set point")).toCompletableFuture().join();
```

The default is 16. To change it for all writes of a client:

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .defaultWritePriority(Priority.of(14))
        .anomalyReports(true)
        .build();
```

A non-commandable property ignores the priority.

## Remove a command

Write NULL at the same priority with `relinquish`. The priority is always explicit:

```java
client.relinquish(device, av1, PropertyIdentifier.PRESENT_VALUE, Priority.of(12)).toCompletableFuture().join();
```

## Write one element of an array

Give the array index in the `PropertyReference`, as for a read: `PropertyReference.of(property, index)`. Index 0 is
the array size; most devices refuse a write to it.

## Write many values in one request

Use WritePropertyMultiple. Each `PropertyValue` has a reference, a value and an optional priority:

```java
client.writePropertyMultiple(device, List.of(
        WriteAccessSpecification.of(av1,
                new PropertyValue(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                        new BACnetValue.Real(19.0f), Priority.of(12)),
                PropertyValue.of(PropertyReference.of(PropertyIdentifier.DESCRIPTION),
                        BACnetValue.CharacterString.of("Night set point")))))
        .toCompletableFuture().join();
```

A value without a priority uses the default priority of the client.

## Find the failed write

The device stops at the first write that fails. The writes before it stay applied. The stage fails with a
`BACnetErrorException` that names the failed write:

```java
client.writePropertyMultiple(device, specs).whenComplete((ok, failure) -> {
    if (failure != null && Failures.unwrap(failure) instanceof BACnetErrorException e) {
        e.firstFailedWrite().ifPresent(w ->
                System.out.println("failed at " + w.object() + " " + w.property() + ": " + e.error()));
    }
});
```

`Failures.unwrap` is a small helper of your application. It removes the `CompletionException` wrapper, see
[Handle errors and timeouts](handle-errors.md#unwrap-the-exception).

## Related

- [Read properties](read-properties.md)
- [Value types reference](../reference/value-types.md)
