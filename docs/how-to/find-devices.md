# How to find and address devices

Use this guide to discover devices, to find objects, and to reach devices that discovery cannot find.

You usually do not need to do anything: each request resolves the device instance to an address by itself. Use the
methods below when you want a list of devices, or when a device is on another network.

## List the devices on the network

```java
List<DiscoveredDevice> all = client.discover(Duration.ofSeconds(3)).toCompletableFuture().join();
```

The client broadcasts one Who-Is and collects the I-Am answers for the time window. Each `DiscoveredDevice` gives
the instance, the address, the maximum APDU length, the segmentation support and the vendor identifier.

To limit the answers to a range of instances:

```java
List<DiscoveredDevice> some = client.discover(1000, 1999, Duration.ofSeconds(3)).toCompletableFuture().join();
```

Use a range on large networks. It decreases the broadcast traffic.

## Watch all I-Am messages

`discoveredDevices()` publishes every I-Am that the client accepts, also I-Am messages that you did not ask for.

```java
client.discoveredDevices().subscribe(new Flow.Subscriber<>() {
    public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
    public void onNext(DiscoveredDevice d) { System.out.println("I-Am " + d.device() + " " + d.address()); }
    public void onError(Throwable t) { }
    public void onComplete() { }
});
```

## Find an object

To find which device holds an object, send a Who-Has with the object identifier or the object name:

```java
List<ObjectLocation> byId = client.whoHas(ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3),
        Duration.ofSeconds(2)).toCompletableFuture().join();
List<ObjectLocation> byName = client.whoHas("Zone 3 Temperature", Duration.ofSeconds(2))
        .toCompletableFuture().join();
```

`ObjectLocation.objectName()` is `null` when the device uses a character set that the library does not decode.

## Get the binding of one device

```java
Optional<DiscoveredDevice> cached = client.knownDevice(device);                        // cache only
DiscoveredDevice bound = client.resolve(device).toCompletableFuture().join();          // cache, else Who-Is
```

`resolve` fails with `BACnetDeviceNotFoundException` when no I-Am arrives within the resolve timeout (3 s by
default, `resolveTimeout(...)` on the builder).

## Register a device that discovery cannot find

Use a static binding for a device on another subnet, or for a configured device that you do not want to discover.

1. Make the address of the device:

   ```java
   BACnetAddress direct = BACnetAddress.ip(InetAddress.getByName("10.20.0.15"), 47808);
   ```

   For a device behind a BACnet router, give the router, the network number and the MAC address of the device on
   that network:

   ```java
   BACnetAddress routed = BACnetAddress.remote(
           new InetSocketAddress(InetAddress.getByName("192.168.10.1"), 47808), 5, new byte[] {0x0C});
   ```

2. Register it. Give the maximum APDU length of the device (50, 128, 206, 480, 1024 or 1476). Without it, the
   client uses 1476.

   ```java
   client.registerDevice(DeviceIdentifier.of(2001), direct, 480);
   ```

A static binding does not expire, and an I-Am does not change it. An I-Am from another address raises the
diagnostic event `STATIC_BINDING_CONTRADICTED`; the binding stays.

A static binding has unknown segmentation. The client then does not send segmented requests to that device.

## Reach a device from behind a NAT

A device on the other side of a NAT can answer a Who-Is with an I-Am that the NAT drops. Discovery then does not
find it. Register the device with its address instead.

1. Get the address of the device as your side of the NAT sees it.
2. Register it with `registerDevice`, as above. The IP network must route your datagrams to that address.
3. Read and write as usual. The NAT lets the answers come back to your requests.

A NAT closes a mapping that stays unused. A COV notification that arrives after that is lost. Use a short subscription
lifetime, so that the renewals keep the mapping open. A NAT that forwards a port to the client does not have this
limit.

## Remove a binding

```java
client.forgetDevice(DeviceIdentifier.of(2001));
```

The next request to that device resolves it again with a Who-Is.

## Related

- [Device addressing](../explanation/device-addressing.md)
- [Client API reference](../reference/client-api.md#discovery-and-addressing)
