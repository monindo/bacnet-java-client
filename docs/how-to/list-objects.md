# How to list the objects of a device

Use this guide to find which objects a device has.

## Read the object list

```java
List<ObjectIdentifier> objects = Blocking.await(client.readObjectList(device), Duration.ofSeconds(60));
```

The client reads the whole `Object_List` in one request. When the device cannot send it in one answer, the client
reads it element by element, in groups. A large device then needs many requests, so allow enough time.

The result keeps the order of the device and has no duplicates.

## Read the names of the objects

Use `readBatch` with the list:

```java
List<PropertyResult> names = Blocking.await(client.readBatch(device, objects.stream()
        .map(o -> ReadAccessSpecification.of(o, PropertyIdentifier.OBJECT_NAME))
        .toList()), Duration.ofSeconds(60));
```

## Handle the failures

- The operation fails with `BACnetOverloadException` when the list is longer than `maxObjectListSize` (10000).
- It also fails that way when more than `maxConcurrentHelperOperations` (64) list and batch reads run.
- When the list changes while the client reads it element by element, the client does not detect it. An element
  that no longer exists fails the operation. Read the list again.

## Related

- [Read many properties](read-many-properties.md)
- [Configuration reference](../bacnet/configuration.md)
