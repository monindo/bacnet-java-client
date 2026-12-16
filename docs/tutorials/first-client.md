# Tutorial: read and write a value

In this tutorial, you make a small Java program that finds the BACnet devices on your network, reads the present
value of an object, writes a new value and then gives the command back. At the end, you know the lifecycle of a
`BACnetClient` and the request model of the library.

Time: about 20 minutes.

## Before you start

You need:

- JDK 21 or later and Maven 3.9 or later.
- bacnet-java-common and bacnet-java-client in your local Maven repository. To install them, run `mvn -B install` in
  `../bacnet-java-common`, then in this repository.
- A BACnet/IP device on the same IPv4 subnet as your computer. The device must have an Analog Value object that
  accepts writes to Present_Value. A simulator in a lab is the best choice.
- The IPv4 address of your computer on the BACnet network, for example `192.168.10.5`.
- The device instance of the device, for example `1001`. If you do not know it, step 4 shows it.

> **Caution:** do not use a device that controls a real installation. A write changes the operation of the device.

## Step 1: Add the dependency

Add the client to the `pom.xml` of your project. Replace `VERSION` with the version in the `pom.xml` of this
repository:

```xml
<dependency>
    <groupId>com.monindo.protocol</groupId>
    <artifactId>bacnet-client</artifactId>
    <version>VERSION</version>
</dependency>
```

If your project uses Java modules, add this line to your `module-info.java`:

```java
requires com.monindo.protocol.bacnet.client;
```

This module also gives you the bacnet-java-common types (values, identifiers, exceptions).

## Step 2: Make the client

Make a class `FirstClient` with this `main` method. Put your own address in `bindAddress`.

```java
import com.monindo.protocol.bacnet.client.BACnetClient;
import java.net.InetAddress;

public class FirstClient {
    public static void main(String[] args) throws Exception {
        try (BACnetClient client = BACnetClient.builder()
                .bindAddress(InetAddress.getByName("192.168.10.5"))
                .build()) {
            System.out.println("State: " + client.getState());
        }
    }
}
```

Run the program. It prints `State: NEW`. The client exists, but it has no socket yet.

The builder has no default bind address. You must choose one: this is a security rule of the library.

## Step 3: Connect

Add `client.connect()` after `build()`, and print the state again:

```java
            client.connect();
            System.out.println("State: " + client.getState());
```

Run the program. It prints `State: CONNECTED`. The client now listens on UDP port 47808.

If `connect()` fails with `BACnetTransportException`, another program uses port 47808 on this address. Stop that
program and try again.

## Step 4: Find the devices

Add these lines after `connect()`:

```java
            List<DiscoveredDevice> devices = client.discover(Duration.ofSeconds(2))
                    .toCompletableFuture().join();
            for (DiscoveredDevice d : devices) {
                System.out.println(d.device() + " at " + d.address());
            }
```

Add the imports `com.monindo.protocol.bacnet.client.DiscoveredDevice`, `java.time.Duration` and `java.util.List`.

Run the program. The client sends a Who-Is broadcast and collects the I-Am answers for 2 seconds. You see one line
for each device, for example `device,1001 at 192.168.10.20:47808`.

Every operation of the client returns a `CompletionStage`. In this tutorial, `toCompletableFuture().join()` waits for
the result. A real application usually does not block (see
[Handle errors and timeouts](../how-to/handle-errors.md)).

> **Note:** if you see no device, read [Choose the network binding](../how-to/choose-network-binding.md).

## Step 5: Read a value

Add these lines. Use the instance of your device:

```java
            DeviceIdentifier device = DeviceIdentifier.of(1001);
            ObjectIdentifier av1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
            BACnetValue value = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE)
                    .toCompletableFuture().join();
            System.out.println("Present value: " + value);
```

The new types are in the package `com.monindo.protocol.bacnet`.

Run the program. You see the present value, for example `Present value: Real[value=20.0]`.

You did not give the address of the device. The client found it with a Who-Is for instance 1001, and it keeps the
answer in its device cache.

## Step 6: Write a value

Add these lines:

```java
            client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                    new BACnetValue.Real(21.5f), Priority.of(12)).toCompletableFuture().join();
            BACnetValue after = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE)
                    .toCompletableFuture().join();
            System.out.println("After write: " + after);
```

Run the program. You see `After write: Real[value=21.5]`.

The write uses priority 12. A commandable object keeps one value for each of the 16 priorities and uses the value
with the highest priority (the lowest number).

## Step 7: Give the command back

A command stays in the device until you relinquish it. Add these lines:

```java
            client.relinquish(device, av1, PropertyIdentifier.PRESENT_VALUE, Priority.of(12))
                    .toCompletableFuture().join();
```

Run the program. The client writes NULL at priority 12. The device again uses the next value in its priority
array, or its relinquish default.

## Step 8: Close the client

The `try`-with-resources block calls `close()` at the end. `close()` releases the socket and the threads. A closed
client cannot connect again: make a new one.

## What you learned

- A client goes from `NEW` to `CONNECTED` with `connect()`, and to `CLOSED` with `close()`.
- The bind address has no default.
- Each operation returns a `CompletionStage`.
- The client finds the address of a device by itself and keeps it in a cache.
- A write uses an explicit priority, and `relinquish` removes the command.

## Next steps

- [Tutorial: monitor a value with COV](monitor-a-value.md)
- [How-to guides](../README.md#user-documentation)
- [Requests and transactions](../explanation/requests-and-transactions.md)
