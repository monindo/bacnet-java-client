# How to export a device to an EDE set

Use `EdeCollector` to read the objects of a device as an EDE (engineering data exchange) set of layout 2.3. Then use
`Ede` of bacnet-java-common to write the four files of the set.

## Collect the set

Give the most objects that you accept. A device with more objects fails the call.

```java
EdeSet set = Blocking.await(EdeCollector.collect(client, device, 5_000), Duration.ofMinutes(2));
```

The collector only reads. It never writes a property and never subscribes. A large device needs many requests, so
allow enough time. A device without ReadPropertyMultiple is read with ReadProperty, which needs more time.

## Set the header

The collector puts the name of the Device object, reference version `1` and today's date (UTC) in the header. Replace
the header to give your own values.

```java
set = set.withHeader(new EdeHeader("Plant room", "3", LocalDate.now().toString(), "J. Doe"));
```

## Write the files

Give a directory and a prefix. The library writes `<prefix>_EDE.csv`, `<prefix>_StateTexts.csv`, `<prefix>_Units.csv`
and `<prefix>_ObjTypes.csv`, and replaces files of the same names.

```java
Ede.writeSet(set, directory, "PlantRoom", EdeWriteOptions.DEFAULT);
```

The default is semicolons and UTF-8. Agree the separator and the character set with the person who reads the files.
For example, many tools on Windows read windows-1252:

```java
Ede.writeSet(set, directory, "PlantRoom", EdeWriteOptions.DEFAULT.withCharset(Charset.forName("windows-1252")));
```

The names and descriptions come from the device. The writer protects the person who opens the files in a
spreadsheet program; see the how-to guide for EDE files of bacnet-java-common.

## What the columns hold

| Column | From |
|---|---|
| keyname, object-name | `Object_Name` |
| description | `Description` |
| present-value-default | `Relinquish_Default`, when the object has a `Priority_Array` |
| min-present-value, max-present-value | `Min_Pres_Value`, `Max_Pres_Value` |
| settable | `Y` when the object has a `Priority_Array`; `N` for the Device object and for inputs and other objects that are not value objects; empty for a value object without a `Priority_Array` |
| supports COV | `N` for all points when the device does not execute SubscribeCOV; `N` for the Device object; else empty |
| hi-limit, low-limit | `High_Limit`, `Low_Limit` |
| state-text-reference | a row of the state-text file: `Inactive_Text` and `Active_Text` of a binary object, `State_Text` of a multi-state object |
| unit-code | `Units` |
| vendor-specific-address | always empty |
| notification-class | `Notification_Class` |

An empty settable field means that a client may try to set the value. An empty supports-COV field means that the
object may support COV. Only a write or a subscription can tell, and the collector does neither.

Objects with the same state texts share one row of the state-text file. A binary row and a multi-state row stay
apart, also when their texts are the same. The unit file and the object-type file list the codes that the points use.

A property that the object does not have, or gives in another type, leaves its column empty. Complete the other
columns in your own code before you write the files: use `EdePoint.toBuilder()` to change a point.

## Handle the failures

- `BACnetOverloadException`: the device has more objects than your maximum, or than `maxObjectListSize`, or too
  many list and batch reads run.
- Each batch asks for the properties of 32 objects (at most 384 properties). Keep `maxBatchReferences` at 384 or
  more.
- Any failure that is not the error of one property fails the call. There is no partial set.
- Cancel the returned stage to stop the reads.

## Related

- [List the objects of a device](list-objects.md)
- [Client API reference](../reference/client-api.md#helpers)
