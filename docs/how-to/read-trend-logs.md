# Read trend logs

Use this guide to read part of a list property with ReadRange. The usual case is the Log_Buffer of a Trend Log
or a Trend Log Multiple object.

## Read the whole list

```java
ObjectIdentifier log = ObjectIdentifier.of(ObjectType.TREND_LOG, 1);
ReadRangeResult r = client.readRange(device, log, PropertyReference.of(PropertyIdentifier.LOG_BUFFER),
        RangeSpec.all()).toCompletableFuture().join();
```

A long log does not fit in one answer. Check `moreItems()`: when it is true, the device returned only part of the
list. Read the rest with a position or a sequence number range.

## Read by position

```java
ReadRangeResult first100 = client.readRange(device, log, PropertyReference.of(PropertyIdentifier.LOG_BUFFER),
        new RangeSpec.ByPosition(1, 100)).toCompletableFuture().join();
```

The count is -32768..32767 and not 0. A negative count reads backwards from the reference index.

## Read new records by sequence number

Trend logs give each record a sequence number. Keep the last number that you read, and ask for the records after it:

```java
long next = lastSequenceNumber + 1;
ReadRangeResult fresh = client.readRange(device, log, PropertyReference.of(PropertyIdentifier.LOG_BUFFER),
        new RangeSpec.BySequenceNumber(next, 500)).toCompletableFuture().join();
long firstSeq = fresh.firstSequenceNumber().orElse(next);
long newLast = firstSeq + fresh.itemCount() - 1;
```

`firstSequenceNumber()` is empty when the device does not send it.

## Read by time

```java
ReadRangeResult sinceMidnight = client.readRange(device, log,
        PropertyReference.of(PropertyIdentifier.LOG_BUFFER),
        new RangeSpec.ByTime(new BACnetValue.Date(2026, 12, 9, BACnetValue.Date.UNSPECIFIED),
                new BACnetValue.Time(0, 0, 0, 0), 1000)).toCompletableFuture().join();
```

## Interpret the items

`itemData()` gives the decoded elements in the order of the device. The client does not split them into items: one
log record is several tagged elements, and some are optional. Give the elements to the type of the property:

```java
List<LogRecord> records = Datatypes.listOf(LogRecord.TYPE).decode(new BACnetValue.ValueList(r.itemData()));
```

For a Trend Log Multiple, use `LogMultipleRecord`. Its record has one value for each logged property.
`decode` throws `BACnetProtocolException` when the elements are not log records.

`itemCount()` is the number of items that the device declared.

The result flags are `firstItem()`, `lastItem()` and `moreItems()`.

The stage fails with `BACnetProtocolException` when the answer does not name the requested object and property, or
when the item count is larger than the number of elements.

## Related

- [Value types reference](../reference/value-types.md)
