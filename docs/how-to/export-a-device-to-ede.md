# How to export a device to an EDE file

Use `EdeCollector` to read the objects of a device as EDE (Engineering Data Exchange) points. Then use `Ede` of
bacnet-java-common to write them.

**The column layout of this library is not verified against the BIG-EU EDE specification. The file may not
interoperate with other tools.** Check it with the other tool before you rely on it.

## Collect the points

Give the most objects that you accept. A device with more objects fails the call.

```java
List<EdePoint> points = Blocking.await(EdeCollector.collect(client, device, 5_000), Duration.ofMinutes(2));
```

The collector only reads. A large device needs many requests, so allow enough time.

## Write the file

Use layout version 4. It has the column for the notification class.

```java
EdeHeader header = new EdeHeader("Plant room", "1", LocalDate.now().toString(), "J. Doe", 4);
try (Writer out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
    Ede.write(new EdeDocument(header, points), out);
}
```

The names and descriptions come from the device. `Ede.write` protects the person who opens the file in a
spreadsheet program; see the how-to guide for EDE files of bacnet-java-common.

## What the columns hold

| Column | From |
|---|---|
| key name, object name | `Object_Name` |
| description | `Description` |
| unit code | `Units` |
| commandable | yes when the object has a `Priority_Array`, no when it answers unknown-property, else empty |
| present value minimum and maximum | `Min_Pres_Value`, `Max_Pres_Value` |
| high and low limit | `High_Limit`, `Low_Limit` |
| notification class | `Notification_Class` |
| present value default, supports COV, state text reference, vendor address | always empty |

A property that the object does not have, or gives in another type, leaves its column empty. Complete the other
columns in your own code before you write the file.

## Handle the failures

- `BACnetOverloadException`: the device has more objects than your maximum, or than `maxObjectListSize`, or too
  many list and batch reads run.
- Each batch asks for the properties of 32 objects (288 properties). Keep `maxBatchReferences` at 288 or more.
- Any failure that is not the error of one property fails the call. There is no partial list.
- Cancel the returned stage to stop the reads.

## Related

- [List the objects of a device](list-objects.md)
- [Client API reference](../reference/client-api.md#helpers)
