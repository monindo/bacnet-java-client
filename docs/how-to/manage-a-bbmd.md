# Manage a BBMD

Use this page to read the tables of a BBMD, or to remove a foreign device from one. The client talks to the BBMD
itself. You need its IPv4 address and UDP port.

## Read the tables

```java
InetSocketAddress bbmd = new InetSocketAddress("192.168.10.1", 47808);
client.readBroadcastDistributionTable(bbmd)
        .thenAccept(table -> table.forEach(e -> log.info("peer {}", e.address())));
client.readForeignDeviceTable(bbmd)
        .thenAccept(table -> table.forEach(e -> log.info("{} expires in {}", e.address(), e.remaining())));
```

## Remove a foreign device

```java
client.deleteForeignDeviceEntry(bbmd, new InetSocketAddress("10.8.0.6", 47808));
```

Many BBMDs refuse this.

## Write the distribution table

`writeBroadcastDistributionTable` works only with BBMDs older than protocol revision 17. A newer BBMD refuses it.
Configure such a BBMD with its own tool.

## Errors

| Failure | Meaning |
|---|---|
| `BACnetProtocolException` | the BBMD refused, or the device is not a BBMD |
| `BACnetTimeoutException` | no answer |
| `BACnetOverloadException` | a call of the same kind to that BBMD is still outstanding |
