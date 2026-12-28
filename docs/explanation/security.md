# Security model

This page explains the security position of the client: what BACnet/IP gives, what the library does, and what your
deployment must do. The project
makes no IEC 62443 claim.

## What BACnet/IP does not give

BACnet/IP has no authentication and no encryption. Any host that reaches UDP port 47808 can:

- read the traffic,
- send an I-Am for any device,
- send a COV or event notification, and
- answer a request in place of the device.

The library cannot correct this in the protocol. It reduces the effect, and it makes attacks visible. Your
deployment must put the client on a segmented building-automation network. BACnet/SC adds TLS 1.3 with mutual
authentication (see [Connect over BACnet/SC](../how-to/use-secure-connect.md)).

## Secure defaults

| Default | Why |
|---|---|
| No default bind address | a client must not listen on every interface by accident |
| No write priority of its own | the device then uses 16, the lowest priority; a higher priority must be a decision of the application |
| Every limit on | a faulty or hostile device cannot use all the memory or threads |
| Drop when in doubt | a malformed or unexpected datagram is dropped, not answered |
| Event notifications accepted only while subscribed | the client does not acknowledge alarms that nobody receives |

Changing a security default in the library needs the approval of the maintainer.

## Defence against forged traffic

- **Answers** match on peer address, invoke id and service choice (see
  [Requests and transactions](requests-and-transactions.md#matching-answers)).
- **COV notifications** match on process identifier, device, object and subscribed address (see
  [COV subscriptions](cov-subscriptions.md#which-notifications-are-delivered)).
- **I-Am messages** are rate-limited, and the cache is bounded. Static bindings cannot be changed by an I-Am, and
  address changes are reported (see [Device addressing](device-addressing.md)).
- **Decoders** check every length before they use it, limit the nesting depth and the number of values, and throw
  only a decode error. A malformed datagram is dropped and reported.
- **Event notifications** are not authenticated. Confirm an alarm with `getEventInformation` before you act on it.

## The library does not act by itself

The library sends device management requests (DeviceCommunicationControl, ReinitializeDevice), time
synchronization, AcknowledgeAlarm, CreateObject, DeleteObject and file writes only when your application calls
them. It never writes at priority 1 by itself.

## Passwords

DeviceCommunicationControl and ReinitializeDevice can carry a password. BACnet sends it in clear text: the network
segmentation is the only protection on the wire. Inside the process, the library limits the copies:

- The API takes a `char[]`, never a `String`, because a `String` cannot be cleared.
- The client copies your array and never changes it. You clear your array.
- The client clears its copy once the request is encoded, and clears the encoded request and the datagram kept for
  retries when the request ends.
- The password never appears in an exception, an event, a log or a `toString()`.

## Visibility

The diagnostic events mark the security-relevant kinds with `securityRelevant()`. Send them to your security log:
malformed datagrams, forged answers, address changes, rate limits and unexpected notifications are often the first
signs of a problem on the network.
