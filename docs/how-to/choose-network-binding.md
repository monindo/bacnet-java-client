# How to choose the network binding

Use this guide to set the address, the port and the broadcast target of the client. The builder has no default
address: `build()` fails with `IllegalStateException` until you choose one.

## Bind to one interface

Use this when the host has one interface on the BACnet network.

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .anomalyReports(true)
        .build();
```

With an IPv4 address, the client sends broadcasts to the directed broadcast address of that interface (for
example `192.168.10.255`). It also receives the broadcasts of that interface, for example broadcast I-Am answers.
Keep a fixed port: with `port(0)` the client receives no broadcast.

## Use BACnet/IPv6

Use this when the BACnet network runs on IPv6. Bind to your IPv6 address.

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("fd00:10::5"))
        .multicastGroup(InetAddress.getByName("ff05::bac0"))   // only if the network does not use ff02::bac0
        .anomalyReports(true)
        .build();
```

The client sends broadcasts to the multicast group. `broadcastAddress(...)` and `broadcastPort(...)` are refused.
The calls that read or change the tables of a BBMD work on IPv4 only.

## Bind to all interfaces

Use this when the host reaches BACnet devices through several interfaces.

```java
BACnetClient client = BACnetClient.builder()
        .bindAllInterfaces()
        .broadcastAddress(InetAddress.getByName("192.168.10.255"))
        .anomalyReports(true)
        .build();
```

1. Call `bindAllInterfaces()`.
2. Set `broadcastAddress(...)` to the broadcast address of the BACnet network. If you do not set it, the client uses
   `255.255.255.255`.
3. Filter the other interfaces with a host firewall. Binding all interfaces makes the attack surface larger.

## Change the port

The default port is 47808 (0xBAC0). To use another one:

```java
        .port(47809)
        .broadcastPort(47809)
```

- `port(0)` binds an ephemeral port. Unicast answers arrive, but broadcast I-Am messages and COV notifications sent
  to 47808 do not. Use it only for tests.
- `broadcastPort(...)` sets the destination port of Who-Is and Who-Has. Its default is the local port, or 47808 when
  the local port is ephemeral. Set it when the devices listen on another port than the client, for example in a
  lab on one host.

## Check the binding

1. Call `connect()`. A `BACnetTransportException` tells you that the socket cannot bind. Usually, another program
   uses the port on that address.
2. Call `discover(Duration.ofSeconds(2))`. An empty list tells you that no I-Am arrived. Check the bind address,
   the broadcast address and the host firewall.

## Related

- [Configuration reference](../bacnet/configuration.md)
- [Security model](../explanation/security-model.md)
