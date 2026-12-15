# Find routers and remote devices

A BACnet router joins two networks, for example BACnet/IP and MS/TP. Use this page to see what is behind the routers
of your network.

## Find the routers

```java
client.discoverRouters(Duration.ofSeconds(3))
        .thenAccept(routers -> routers.forEach(r -> log.info("{} reaches {}", r.router(), r.networks())));
```

One discovery keeps at most 64 routers, with 1024 networks each.

## Find the devices of one network

```java
client.discoverNetwork(200, Duration.ofSeconds(3))
        .thenAccept(devices -> devices.forEach(d -> log.info("{} at {}", d.device(), d.address())));
```

Only the routers forward this Who-Is. The other networks do not receive it. Then read, write and subscribe as for a
local device.

## Ask for the number of the local network

```java
client.discoverNetworkNumber(Duration.ofSeconds(3))
        .thenAccept(number -> log.info("network {}", number));
```

The result is empty when no other device answers.

## When a router cannot deliver

The request ends with `BACnetTimeoutException`. A router can also send a rejection, which the client reports as a
`NETWORK_REJECTED` diagnostic event.
