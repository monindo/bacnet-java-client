# How to connect over BACnet/SC

Use this guide to make the client a BACnet Secure Connect (BACnet/SC) node. The client then connects to a hub over
TLS 1.3 with WebSocket, and talks to the other nodes through it. The API of the client does not change.

## Before you start

You need:

- The `wss://` URI of the primary hub, and optionally of a failover hub.
- An operational certificate for the client and its private key, in PEM files.
- The certificates of the CAs that sign the certificates of the hub and the peers, in PEM files.
- A device UUID for the client. Generate it once, store it, and use the same UUID each time.

## Configure the client

```java
SecureConnect sc = SecureConnect.builder(URI.create("wss://hub.site3.example:4443"), storedDeviceUuid)
        .failoverHub(URI.create("wss://hub2.site3.example:4443"))
        .credentials(Path.of("/etc/bacnet/client.pem"), Path.of("/etc/bacnet/client.key"),
                List.of(Path.of("/etc/bacnet/ca.pem")))
        .build();
BACnetClient client = BACnetClient.builder()
        .secureConnect(sc)
        .anomalyReports(true)
        .build();
client.connect();
```

Do not call `bindAddress(...)` or `bindAllInterfaces()`: `secureConnect(...)` replaces them, and `build()` fails
when you combine them.

## Know what `connect()` checks

`connect()` fails, and the client does not connect, when:

- a certificate, key or CA file is missing, malformed or expired, or
- the hub cannot be reached.

After `connect()`, the client re-establishes a lost hub connection in the background. While there is no hub
connection, requests fail at once.

## Use the optional settings

| Setting | Use |
|---|---|
| `revocationList(Path)` | apply a CRL file to peer certificates (no network fetch) |
| `peerIdentity(String)` | require this DNS name or IP address in the SAN of every peer certificate |
| `vmac(byte[])` | a fixed 6-octet VMAC; by default the client draws a random one |
| `heartbeat`, `connectWait`, `disconnectWait`, `minimumReconnect`, `maximumReconnect` | connection timers |
| `directConnectInitiate(true)`, `maxDirectConnections`, `directConnectIdleClose`, `directPeer` | direct connections to peers (off by default) |

The [BACnet/SC settings reference](../reference/secure-connect-settings.md) gives the ranges and defaults.

## Address devices

Discovery works as on BACnet/IP. A device address is then a VMAC (`BACnetAddress.sc(vmac)`) instead of an IP
address and port.
