# bacnet-java-client

[![Maven](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fbacnet-client%2Fmaven-metadata.xml&label=maven.monindo.com)](https://maven.monindo.com/com/monindo/protocol/bacnet-client/maven-metadata.xml)
[![Javadoc](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fmaven.monindo.com%2Fcom%2Fmonindo%2Fprotocol%2Fbacnet-client%2Fmaven-metadata.xml&label=Javadoc&color=blue)](https://maven.monindo.com/com/monindo/protocol/bacnet-client/0.2.0/javadoc/index.html)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-blue)](https://maven.monindo.com/com/monindo/protocol/bacnet-client/0.2.0/bacnet-client-0.2.0-cyclonedx.json)
[![Licence](https://img.shields.io/github/license/monindo/bacnet-java-client)](LICENSE)
[![Java 21](https://img.shields.io/badge/Java-21%2B-orange)](https://openjdk.org/projects/jdk/21/)

A BACnet client library for Java. It finds BACnet devices, reads and writes their properties, and follows their
values, alarms and trend logs over BACnet/IP, BACnet/IPv6 and BACnet/SC. It is part of the
[Monindo protocol libraries](#monindo-protocol-libraries).

`com.monindo.protocol:bacnet-client` · Java 21 or later · AGPL-3.0-only · no runtime dependency outside the JDK and
bacnet-java-common

**Tested against four independent BACnet implementations, in 24 server and network setups:** 826 of 856 tests pass,
and the other 30 meet a known deviation of the server. See the [compatibility matrix](docs/reference/compatibility.md).

## Good at

- Discovery: Who-Is and I-Am, Who-Has and I-Have, routers and remote networks, a bounded device cache, static
  bindings.
- Properties: ReadProperty, ReadPropertyMultiple, WriteProperty and WritePropertyMultiple, with array indexes and
  write priorities. Batch reads split themselves when an answer does not fit the device.
- COV: SubscribeCOV, SubscribeCOVProperty and SubscribeCOVPropertyMultiple, with renewal, resubscription after a
  reconnect and delivery through `java.util.concurrent.Flow` with back-pressure.
  [Monitoring](docs/how-to/monitor-a-property.md) polls a device that refuses the subscription.
- Alarms and events, trend logs (ReadRange), files, CreateObject and DeleteObject, device management, time
  synchronization, and the tables of a BBMD.
- Networks: BACnet/IP, [BACnet/IPv6](docs/how-to/choose-network-binding.md) and
  [BACnet/SC](docs/how-to/use-secure-connect.md) (TLS 1.3, mutual authentication, failover hub). Foreign-device
  registration, also from behind NAT.
- Segmented requests and answers, retries, and a limit on every queue, cache, buffer and decoder.

## Good to know

- Version 0.x: the API can change before 1.0.
- The tests use software implementations only. Test the client with your devices before you rely on it.
- There is no MS/TP data link. The client reaches MS/TP devices through a BACnet router.
- The client has no default network interface: you choose the bind address.

## Add the dependency

The library is in the Maven repository of Monindo. Add the repository to the `pom.xml` of your project:

```xml
<repositories>
    <repository>
        <id>monindo</id>
        <url>https://maven.monindo.com</url>
    </repository>
</repositories>
```

Then add the dependency:

```xml
<dependency>
    <groupId>com.monindo.protocol</groupId>
    <artifactId>bacnet-client</artifactId>
    <version>0.2.0</version>
</dependency>
```

With Gradle:

```kotlin
repositories {
    mavenCentral()
    maven("https://maven.monindo.com")
}

dependencies {
    implementation("com.monindo.protocol:bacnet-client:0.2.0")
}
```

The client brings bacnet-common with it.

## Quick start

```java
try (BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))   // no default: choose the interface
        .anomalyReports(true)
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

[Read and write a value](docs/tutorials/first-client.md) explains each line.

## Documentation

| You want to | Read |
|---|---|
| Start from zero | [Read and write a value](docs/tutorials/first-client.md) |
| Follow a value | [Monitor a value](docs/tutorials/monitor-a-value.md) |
| Find devices, also on other networks | [Find devices](docs/how-to/find-devices.md) |
| Use BACnet/SC | [Use Secure Connect](docs/how-to/use-secure-connect.md) |
| Handle errors and timeouts | [Handle errors](docs/how-to/handle-errors.md) |
| Check a device or library | [Compatibility](docs/reference/compatibility.md) |
| See every public class and method | [Javadoc](https://maven.monindo.com/com/monindo/protocol/bacnet-client/0.2.0/javadoc/index.html) |
| See every page | [Documentation](docs/README.md) |
| See what changed in each version | [Changelog](CHANGELOG.md) |

## Tested with

The client was tested on 2026-12-15, in containers on an isolated network, against unmodified third-party projects.
No physical device was tested.

- Servers: bacnet-stack 1.8.0-rc4 (BACnet/IP with and without segmentation, BACnet/IPv6, BACnet/SC), BACnet4J
  7.0.0-SNAPSHOT, sme-bacnet-sim 0.8.1 (built on BACpypes3) and @bacnet-js/device 0.8.0.
- Routers and BBMDs: bacnet-stack, BACpypes3 and BACnet4J, also behind NAT and between BACnet/IPv4 and BACnet/IPv6.

The [compatibility matrix](docs/reference/compatibility.md) gives the result of each area, and each deviation of a
server.

## Build

To build the library from the sources, you need JDK 21 or later and Maven 3.9 or later. Clone `bacnet-java-common`
and `bacnet-java-client` into the same parent directory. Build them in that order. In each repository, run:

```bash
mvn -B install
```

## Security

BACnet/IP and BACnet/IPv6 have no authentication and no encryption. Use BACnet/SC when the network cannot be trusted.
Otherwise, run the client only on a segmented building-automation network, behind a firewall.
[Security model](docs/explanation/security.md) explains what the client protects against and what your
deployment must do. The project does not claim IEC 62443 compliance or certification.

To report a vulnerability, read [SECURITY.md](SECURITY.md). To report a bug or ask for a feature, read
[CONTRIBUTING.md](CONTRIBUTING.md).

## SBOM and signatures

Each release in the Maven repository has an SBOM, in the CycloneDX format. It lists the library and its dependencies,
with their versions and licences. Read the
[SBOM of the latest release](https://maven.monindo.com/com/monindo/protocol/bacnet-client/0.2.0/bacnet-client-0.2.0-cyclonedx.json).

Monindo signs each file of a release with its release key. The signature of a file is the file with `.asc` added to
its name, in the same folder. The release key:

- User ID: `Monindo <dev@monindo.com>`
- Fingerprint: `9B89 50E0 AE27 1249 B236  D753 7F60 8781 D422 5E28`

To verify the jar of the latest release, download the jar and its signature, get the key from a key server, then
verify the signature:

```bash
URL=https://maven.monindo.com/com/monindo/protocol/bacnet-client/0.2.0
curl -fsSLO "$URL/bacnet-client-0.2.0.jar"
curl -fsSLO "$URL/bacnet-client-0.2.0.jar.asc"
gpg --keyserver hkps://keys.openpgp.org --recv-keys 9B8950E0AE271249B236D7537F608781D4225E28
gpg --verify bacnet-client-0.2.0.jar.asc bacnet-client-0.2.0.jar
```

gpg must print `Good signature from "Monindo <dev@monindo.com>"`. If it warns that the key is not certified, make
sure that the fingerprint that it prints is the fingerprint above.

## Monindo protocol libraries

Monindo publishes open-source Java libraries and command-line tools for building and industrial automation protocols.
They share one design: Java 21 or later, no third-party runtime dependency in the core libraries, network writes
refused by a server until the application allows them, and tests against independent third-party implementations.

| Protocol | Shared layer | Client | Server | Command line | Other |
|---|---|---|---|---|---|
| BACnet | [bacnet-java-common](https://github.com/monindo/bacnet-java-common) | [bacnet-java-client](https://github.com/monindo/bacnet-java-client) | [bacnet-java-server](https://github.com/monindo/bacnet-java-server) | [bacnet-cli](https://github.com/monindo/bacnet-cli) (`bacnet`) | |
| EtherNet/IP and CIP | [ethip-java-common](https://github.com/monindo/ethip-java-common) | [ethip-java-client](https://github.com/monindo/ethip-java-client) | [ethip-java-server](https://github.com/monindo/ethip-java-server) | [ethip-cli](https://github.com/monindo/ethip-cli) (`ethip`) | |
| Modbus | [modbus-java-common](https://github.com/monindo/modbus-java-common) | [modbus-java-client](https://github.com/monindo/modbus-java-client) | [modbus-java-server](https://github.com/monindo/modbus-java-server) | [modbus-cli](https://github.com/monindo/modbus-cli) (`modbus`) | [modbus-java-serial](https://github.com/monindo/modbus-java-serial) (serial ports) |
| S7comm | [s7comm-java-common](https://github.com/monindo/s7comm-java-common) | [s7comm-java-client](https://github.com/monindo/s7comm-java-client) | [s7comm-java-server](https://github.com/monindo/s7comm-java-server) | [s7comm-cli](https://github.com/monindo/s7comm-cli) (`s7`) | |

## Licence

AGPL-3.0-only. See [LICENSE](LICENSE) and [NOTICE](NOTICE).

BACnet is a registered trademark of ASHRAE. This project is not affiliated with or endorsed by ASHRAE.
