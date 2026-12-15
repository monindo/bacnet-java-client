# How to read a large number of properties

Use this guide when you have more properties than one request can carry, or when you do not know what the device
can answer. For a few properties, use [ReadPropertyMultiple](read-properties.md).

## Read a batch

```java
List<ReadAccessSpecification> wanted = objects.stream()
        .map(o -> ReadAccessSpecification.of(o, PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.STATUS_FLAGS))
        .toList();
List<PropertyResult> results = Blocking.await(client.readBatch(device, wanted), Duration.ofSeconds(60));
```

The client splits the list into requests of 20 properties and sends at most 2 at a time. When a request or its
answer is too large, the client halves it. When the device does not support ReadPropertyMultiple, the client uses
ReadProperty.

## Read the results

There is one result for each property, in the order that you asked. Each one has a value or the error of the device:

```java
for (PropertyResult r : results) {
    r.value().ifPresent(v -> System.out.println(r.object() + " " + r.reference() + " = " + v));
    r.error().ifPresent(e -> System.out.println(r.object() + " " + r.reference() + " failed: " + e));
}
```

## Handle the failures

The whole operation fails on a timeout, a disconnect, an overload or a wrong answer. You then get no partial result.

Do not use `ALL`, `REQUIRED` or `OPTIONAL` in a batch. The client refuses them with `IllegalArgumentException`.

A batch of more than `maxBatchReferences` (10000) properties fails with `BACnetOverloadException`. To change the
limits, see [Tune the limits](tune-limits.md).

## Related

- [List the objects of a device](list-objects.md)
- [Wait for a result](call-blocking.md)
