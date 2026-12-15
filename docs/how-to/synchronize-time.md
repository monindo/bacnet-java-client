# How to synchronize the time of devices

Use this guide to send the time to one device or to all devices on the local network.

## Send the local time to one device

```java
client.timeSynchronization(device, LocalDateTime.now()).toCompletableFuture().join();
```

## Send UTC to one device

```java
client.utcTimeSynchronization(device, Instant.now()).toCompletableFuture().join();
```

Use UTC when the device knows its UTC offset (its UTC_Offset property). Use the local time for other devices.

## Send the time to all devices

```java
client.broadcastTimeSynchronization(LocalDateTime.now()).toCompletableFuture().join();
client.broadcastUtcTimeSynchronization(Instant.now()).toCompletableFuture().join();
```

The client sends the broadcast to the broadcast address of the client (see
[Choose the network binding](choose-network-binding.md)).

## Know the limits

- These services are unconfirmed. The stage completes when the datagram is sent. The device does not tell you if it
  set its clock.
- For one device, the client resolves the address first if needed. The stage can then fail with
  `BACnetDeviceNotFoundException`.
- The year must be 1900..2154. The time goes to the hundredth of a second.
- The library never sends the time by itself. Schedule the calls in your application.
