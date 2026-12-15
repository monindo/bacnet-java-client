# How to create and delete objects

Use this guide to create an object in a device and to delete it.

## Create an object and let the device choose the instance

```java
ObjectIdentifier created = client.createObject(device, ObjectType.ANALOG_VALUE, List.of(
        PropertyValue.of(PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
                BACnetValue.CharacterString.of("Zone 3 offset")),
        PropertyValue.of(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), new BACnetValue.Real(0f))))
        .toCompletableFuture().join();
```

The result is the identifier of the new object. The client checks that its type is the type that you asked for.

## Create an object with a given identifier

```java
ObjectIdentifier wanted = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 50);
client.createObject(device, wanted, List.of()).toCompletableFuture().join();
```

The client checks that the device returns the same identifier.

## Find a refused initial value

When the device refuses an initial value, the stage fails with a `BACnetErrorException`. `firstFailedElement()`
gives the position of the refused value in your list, starting at 1:

```java
client.createObject(device, ObjectType.ANALOG_VALUE, initialValues).whenComplete((id, failure) -> {
    if (failure != null && Failures.unwrap(failure) instanceof BACnetErrorException e) {
        e.firstFailedElement().ifPresent(i -> System.out.println("value " + i + " refused: " + e.error()));
    }
});
```

`Failures.unwrap` is described in [Handle errors and timeouts](handle-errors.md#unwrap-the-exception).

## Delete an object

```java
client.deleteObject(device, ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 50)).toCompletableFuture().join();
```

A device does not delete its Device object. It answers with the error object / object-deletion-not-permitted.

## Related

- [Client API reference](../reference/client-api.md#object-management)
