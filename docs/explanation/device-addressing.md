# Device addressing

This page explains how the client finds the address of a device, and why it trusts some bindings more than others.

## Instances, not addresses

Your code names a device by its instance (`DeviceIdentifier.of(1001)`), not by an IP address. BACnet devices
change address (DHCP, replacement, routers), but their instance stays the same. The client keeps the binding from
instance to address in a cache.

## How a binding is made

There are two sources:

- **Discovery.** The device sends an I-Am. The client keeps the address, the maximum APDU length, the segmentation
  support and the vendor. An I-Am comes as an answer to a Who-Is, or unsolicited when a device starts.
- **Registration.** Your application calls `registerDevice(device, address, maxApdu)`. Use this for devices that a
  broadcast cannot reach.

When a request names a device that is not in the cache, the client sends a Who-Is for that instance only. It waits for
the I-Am up to the resolve timeout. Requests to the same device during this wait share the same resolution.

## Why discovered bindings expire

A discovered binding expires after the cache TTL (1 hour by default) without a new I-Am. The next request then
resolves the device again. So a device that moved is found again without a restart of the client.

The cache holds at most `maxDeviceCacheEntries` entries (10000). When it is full, the client removes the discovered
entry seen least recently. A flood of I-Am messages, true or forged, therefore cannot use all the memory. The
client also accepts at most `maxIAmPerSecond` I-Am messages (200).

## Why static bindings are stronger

BACnet/IP has no authentication: any host can send an I-Am with any instance. An I-Am could redirect your writes to
another host.

- A static binding never expires, and no I-Am changes it. An I-Am that contradicts it raises
  `STATIC_BINDING_CONTRADICTED`.
- When a discovered device announces a new address, the client raises `DEVICE_ADDRESS_CHANGED`. This can be a real
  move or an attack. Send this event to your security log.

For critical devices, a static binding is the safer choice.

## Devices on other networks

A broadcast does not cross an IP router, so discovery stays on the local subnet. To reach devices on another IP
subnet:

- run the client on a node that registers as a foreign device with a BBMD of that subnet; or
- register the device with its IP address, if the IP network routes to it; or
- register it behind a BACnet router with `BACnetAddress.remote(router, network, mac)`.

Behind a NAT, the client can register with a BBMD as a foreign device. But if the NAT forwards no port, an I-Am that a
device sends to the client alone does not pass. Register such a device with its address.

An I-Am that a router or a BBMD forwards gives the address of the originating device, and the client uses that
address.

## COV and addresses

The client accepts a COV notification only from the address of the subscribed device. A notification from another
address is dropped and reported. See [COV subscriptions](cov-subscriptions.md).
