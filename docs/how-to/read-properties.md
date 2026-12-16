# How to read properties

Use this guide to read one property, one element of an array, or many properties in one request.

## Read one property

```java
BACnetValue pv = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE)
        .toCompletableFuture().join();
```

The result type depends on the property. Use a `switch` on the sealed `BACnetValue` type:

```java
String text = switch (pv) {
    case BACnetValue.Real r -> Float.toString(r.value());
    case BACnetValue.Enumerated e -> Long.toString(e.value());
    case BACnetValue.Null n -> "null";
    default -> pv.toString();
};
```

## Read an array or a list

When you read a whole array or list property, the result is a `BACnetValue.ValueList`:

```java
BACnetValue v = client.readProperty(device, device.objectIdentifier(), PropertyIdentifier.OBJECT_LIST)
        .toCompletableFuture().join();
if (v instanceof BACnetValue.ValueList list) {
    for (BACnetValue element : list.values()) {
        System.out.println(element);
    }
}
```

A large Object_List can be larger than one APDU. The client receives segmented answers up to the limits in
`ClientLimits` (64 segments of 1476 octets by default). If the device does not send segments, read the array one
element at a time.

## Read one element of an array

Give the array index in a `PropertyReference`. Index 0 gives the number of elements:

```java
BACnetValue count = client.readProperty(device, device.objectIdentifier(),
        PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 0)).toCompletableFuture().join();
BACnetValue first = client.readProperty(device, device.objectIdentifier(),
        PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 1)).toCompletableFuture().join();
```

## Read many properties in one request

Use ReadPropertyMultiple. One `ReadAccessSpecification` names one object and its properties:

```java
List<PropertyResult> results = client.readPropertyMultiple(device, List.of(
        ReadAccessSpecification.of(av1, PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.OBJECT_NAME),
        ReadAccessSpecification.of(ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3),
                PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.STATUS_FLAGS)))
        .toCompletableFuture().join();
```

The results come in request order. Each result has a value or its own error. Check each one:

```java
for (PropertyResult r : results) {
    if (r.isSuccess()) {
        System.out.println(r.object() + " " + r.reference() + " = " + r.value().orElseThrow());
    } else {
        System.out.println(r.object() + " " + r.reference() + " failed: " + r.error().orElseThrow());
    }
}
```

An unknown property gives an error for that property only. The stage fails only when the whole request fails.

## Read all properties of an object

Use the special identifier `ALL`. The device returns one result for each property it has:

```java
List<PropertyResult> every = client.readPropertyMultiple(device, List.of(
        ReadAccessSpecification.of(av1, PropertyIdentifier.ALL))).toCompletableFuture().join();
```

## Related

- [Read a large number of properties](read-many-properties.md)
- [List the objects of a device](list-objects.md)
- [Value types reference](../reference/value-types.md)
- [Handle errors and timeouts](handle-errors.md)

## Read a constructed value as a Java record

Pass the datatype as the last argument.

```java
client.readProperty(device, schedule, PropertyReference.of(PropertyIdentifier.PRIORITY_FOR_WRITING),
        Datatypes.UNSIGNED);
```

`writeProperty` takes the datatype and the Java value in the same way. For more about typed values, see
the typed values page of bacnet-java-common.
