# How to read and write files

Use this guide to read or write a File object with AtomicReadFile and AtomicWriteFile. A file has stream access
(octets) or record access (records). Use the methods that agree with the access method of the file: the answer must
use the method that you asked for.

## Read a stream file

Read in blocks until `endOfFile()` is true:

```java
ObjectIdentifier file = ObjectIdentifier.of(ObjectType.FILE, 1);
ByteArrayOutputStream out = new ByteArrayOutputStream();
long position = 0;
FileStreamResult block;
do {
    block = client.atomicReadFile(device, file, position, 1024).toCompletableFuture().join();
    out.write(block.data().octets());
    position += block.data().length();
} while (!block.endOfFile() && block.data().length() > 0);
```

The device can return fewer octets than you asked for. Use the length of the data to move the position.

## Read a record file

```java
FileRecordResult records = client.atomicReadFileRecords(device, file, 0, 10).toCompletableFuture().join();
for (BACnetValue.OctetString record : records.records()) {
    System.out.println(record.length() + " octets");
}
```

## Write a stream file

```java
long writtenAt = client.atomicWriteFile(device, file, 0, data).toCompletableFuture().join();
```

- Give `-1` as the start position to append to the file.
- The result is the position where the device wrote the data.
- The client copies `data`. You can change the array after the call.

## Write records

```java
long firstRecord = client.atomicWriteFileRecords(device, file, -1, List.of(recordA, recordB))
        .toCompletableFuture().join();
```

## Write more than one APDU

When the data is larger than the maximum APDU of the device, the client sends the request in segments. It does this
only when:

- the I-Am of the device announces that it receives segments (`RECEIVE` or `BOTH`), and
- the request needs `maxSegmentsAccepted` segments or less (64 by default).

In other cases, the stage fails with `BACnetProtocolException` before the client sends anything. A device that you
registered with `registerDevice` has unknown segmentation: write smaller blocks to it.

## Related

- [Requests and transactions](../explanation/requests-and-transactions.md#segmentation)
