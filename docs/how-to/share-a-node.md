# How to give the client a Device identity or a shared node

Every BACnet device answers ReadProperty of its Device object. Use this guide when other devices must identify your
application, or when the same application also runs a server on the same port.

## Give a client-only application an identity

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .device(1234, "operator workstation")
        .vendor(999, "Example")
        .anomalyReports(true)
        .build();
client.connect();
```

1. Choose a device instance that no other device uses on the BACnet network.
2. Call `vendor(...)` with your vendor identifier.
3. Call `connect()`. The client now answers Who-Is, Who-Has and ReadProperty of its Device object.

Without `device(...)`, the client answers none of these.

## Share a node with a server

A client and a server cannot both bind UDP port 47808. Give them one node.

```java
BACnetNode node = BACnetNode.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .device(1234, "gateway")
        .vendor(999, "Example")
        .anomalyReports(true)
        .build();
BACnetClient client = BACnetClient.builder()
        .node(node)
        .build();
client.connect();
```

1. Set the binding, identity, timers and threads on the node, not on the client.
2. Give the same node to the server builder.
3. Call `close()` on the client and the server, then on the node.

While a DeviceCommunicationControl request forbids communication, the requests of the client fail with
`BACnetTransportException`.

## Related

- [Client API](../reference/client-api.md)
- [How to choose the network binding](choose-network-binding.md)
