# How to send messages and commands

Each call takes a record of the package `com.monindo.protocol.bacnet.type`. Many devices do not execute these
services. Such a device answers with a Reject, and the stage ends with a `BACnetRejectException`.

## Send a text message

```java
ObjectIdentifier self = ObjectIdentifier.of(ObjectType.DEVICE, 1);
client.textMessage(device, new TextMessage(self, Optional.empty(), 0,
        BACnetValue.CharacterString.of("Filter change due")));
```

Use `sendTextMessage` when you need no acknowledgement.

## Call a vendor service

Use `privateTransfer` with the vendor identifier and the service number of the vendor. Use `sendPrivateTransfer` for
the unconfirmed form.

## Silence or reset life safety devices

Use `lifeSafetyOperation`. The request names your process, your name, the operation and optionally one object.

## Write to channel groups

Use `writeGroup` for one device and `broadcastWriteGroup` for all networks. There is no answer: read the values back
to know the result.

### Devices that use another WriteGroup layout

Some stacks do not read the layout of the standard. They ignore your request, and nothing tells you so. Send their
layout to them:

```java
client.writeGroup(device, request, WriteGroupLayout.PRIORITY_FIRST_TAGGED_VALUE);
```

| Layout | Devices built on |
|---|---|
| `STANDARD` (default) | stacks that follow the published errata |
| `PRIORITY_FIRST_TAGGED_VALUE` | bacnet-stack |
| `PRIORITY_FIRST_UNTAGGED_VALUE` | BACnet4J |

- Check the layout once: write a value, then read a member of the channel.
- Each send in another layout than `STANDARD` raises a `NON_STANDARD_ENCODING` event.
- `broadcastWriteGroup` takes a layout too. Only the devices that read this layout act on it.

To receive these layouts, set `acceptNonStandardWriteGroup(true)` on the client builder. Without it, the client drops
the request. The `MALFORMED_DATAGRAM` event names the layout and this option.

## Assign a device identity

- Use `broadcastYouAre` to give a device identifier or a MAC address to the device with a vendor, a model and a serial
  number.
- Use `broadcastWhoAmI` to ask for an identity.

## Query an audit log, or send an authentication request

Use `auditLogQuery`, `auditNotification` and `authRequest`. The library encodes and decodes these requests. It does
not issue or check tokens.

## Receive messages from devices

Subscribe to `receivedMessages()`. Each item gives the source address, the confirmed flag and the decoded record.
The client acknowledges a confirmed message only while you are subscribed. It changes nothing by itself.

The source address is not authenticated on BACnet/IP. Do not act on a message without a check of your own.
