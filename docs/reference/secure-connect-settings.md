# BACnet/SC settings reference

Type `com.monindo.protocol.bacnet.SecureConnect` (module bacnet-java-common). Give it to
`BACnetClient.Builder.secureConnect(...)`. It replaces `bindAddress(...)` and `bindAllInterfaces()`.

Make it with `SecureConnect.builder(URI primaryHub, UUID deviceUuid)`, then `build()`. A value outside the range
that the standard requires an implementation to support is refused with `IllegalArgumentException`.

## Required

| Setting | Value |
|---|---|
| `primaryHub` (factory argument) | URI of the primary hub; only `wss://` |
| `deviceUuid` (factory argument) | RFC 4122 UUID; generate it once, store it, never change it |
| `credentials(Path certificate, Path privateKey, List<Path> caCertificates)` | operational certificate and private key (PEM), and at least one CA certificate (PEM) |

## Optional

| Setting | Default | Range / notes |
|---|---|---|
| `failoverHub(URI)` | none | `wss://` |
| `vmac(byte[])` | random 6-octet VMAC | 6 octets, not all zero, not all one |
| `revocationList(Path)` | none | CRL file applied to peer certificates; no network fetch |
| `peerIdentity(String)` | none (no host-name check) | DNS name or IP address that every peer certificate must have as a SAN |
| `minimumReconnect(Duration)` | 10 s | 2..300 s |
| `maximumReconnect(Duration)` | 600 s | 2..600 s; the reconnect time doubles from the minimum to the maximum |
| `connectWait(Duration)` | 10 s | 5..300 s |
| `disconnectWait(Duration)` | 10 s | 5..300 s |
| `heartbeat(Duration)` | 60 s | 3..300 s |
| `maxBvlc(int)` | 1600 | 1500..65535 octets |
| `maxNpdu(int)` | 1497 | 1497..65535 octets |
| `directConnectInitiate(boolean)` | `false` | open direct connections to peers |
| `maxDirectConnections(int)` | 8 | 0..64; 0 disables opening them |
| `directConnectIdleClose(Duration)` | 600 s | 60 s..24 h |
| `directPeer(byte[] peerVmac, List<URI> wssUris)` | none | known URIs of a peer for direct connections; at most 64 peers, 8 URIs each |

## Fixed behaviour

- TLS 1.3 only, with mutual authentication.
- The trust anchors are the configured CA certificates only, never the platform trust store.
- Without `directConnectInitiate(true)`, the node talks only through its hub. With it, the hub path stays the
  fallback.
