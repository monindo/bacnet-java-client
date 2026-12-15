# bacnet-client

A BACnet **client** library for Java 21 or later. It finds BACnet devices, reads and writes their properties, and
follows their values and alarms. Its only runtime dependency is bacnet-common (same project, same licence). Licence:
AGPL-3.0-only (see [LICENSE](LICENSE) and [NOTICE](NOTICE)).

The library has three repositories:

| Repository | Maven artifact | Content |
|---|---|---|
| bacnet-java-common | `com.monindo.protocol:bacnet-common` | values, identifiers, exceptions, enumerations; codecs, transports, transaction state machine; the node that a client and a server share |
| bacnet-java-client | `com.monindo.protocol:bacnet-client` | the client (`BACnetClient`) |
| bacnet-java-server | `com.monindo.protocol:bacnet-server` | the server (`BACnetServer`) |

Status: in development, no stable version yet.

## What it does

- Networks: BACnet/IP (IPv4), [BACnet/IPv6](docs/how-to/choose-network-binding.md) and
  [BACnet/SC](docs/how-to/use-secure-connect.md). Devices behind a BACnet router are reached through it.
- Discovery: Who-Is / I-Am (whole network, one remote network or an instance range), Who-Has / I-Have, routers, a
  bounded device cache, application-registered (static) bindings.
- Properties: ReadProperty, ReadPropertyMultiple, WriteProperty, WritePropertyMultiple, with array indexes and
  explicit write priorities (default 16); AddListElement and RemoveListElement.
- COV: SubscribeCOV, SubscribeCOVProperty and SubscribeCOVPropertyMultiple, confirmed or unconfirmed notifications,
  renewal at 80 % of the lifetime, resubscription after reconnect, delivery through `java.util.concurrent.Flow` with
  back-pressure. [Monitoring](docs/how-to/monitor-a-property.md) polls a device that does not accept the subscription.
- Alarms and events: event notifications, GetEventInformation, GetAlarmSummary, GetEnrollmentSummary, AcknowledgeAlarm.
- Trend logs (ReadRange), files (AtomicReadFile, AtomicWriteFile), CreateObject and DeleteObject.
- Device management: DeviceCommunicationControl, ReinitializeDevice, time synchronization, the tables of a BBMD.
- PrivateTransfer, TextMessage, LifeSafetyOperation, WriteGroup, Who-Am-I, You-Are, audit services and AuthRequest.
- Typed Java records for the constructed datatypes, and export of a device to an EDE point list.
- Transactions: invoke-id matching on peer, invoke id and service; retries; segmented requests and answers.
- Bounds on every queue, cache, buffer and decoder, plus diagnostics events and counters.

## Example

```java
try (BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))   // no default: choose the interface
        .build()) {
    client.connect();
    List<DiscoveredDevice> devices = client.discover(Duration.ofSeconds(2)).toCompletableFuture().join();
    DeviceIdentifier device = DeviceIdentifier.of(1001);
    ObjectIdentifier av1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    BACnetValue value = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE)
            .toCompletableFuture().join();
    client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
            new BACnetValue.Real(21.5f), Priority.of(12)).toCompletableFuture().join();
}
```

Start with the tutorial [Read and write a value](docs/tutorials/first-client.md). The
[documentation index](docs/README.md) lists every guide and reference page.

## Building

You need JDK 21 or later and Maven 3.9 or later. Install bacnet-common first (`mvn -B install` in
`../bacnet-java-common`).

```
mvn -B install
```

## Security

BACnet/IP has no authentication and no encryption. Run this client only on a segmented building-automation network,
and restrict the hosts that can reach the BACnet port with a firewall. [Security model](docs/explanation/security-model.md)
explains what the client protects against and what your deployment must do. The project does not claim IEC 62443
compliance or certification.

To report a vulnerability, read [SECURITY.md](SECURITY.md).

## Documentation

[docs/README.md](docs/README.md) lists every page. To build the project, report a bug or ask for a
feature, read [CONTRIBUTING.md](CONTRIBUTING.md).
