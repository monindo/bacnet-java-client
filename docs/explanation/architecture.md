# Architecture

bacnet-java-client is the BACnet/IP client. It runs on bacnet-java-common's codecs, transport and transaction state
machine (see `bacnet-java-common/docs/explanation/architecture.md`, which also lists the modules and their exports).

## Layers

```
application ──► BACnetClient (API)                         com.monindo.protocol.bacnet.client           exported
                   │
                   ▼
               DefaultBACnetClient  DeviceCache  CovManager  HotPublisher/BoundedSubscription
                   │                                         com.monindo.protocol.bacnet.client.internal internal
                   ▼
               bacnet-java-common: BACnetNode (receive path, TransactionManager), codecs, UdpTransport, Diagnostics
```

Only `com.monindo.protocol.bacnet.client` is exported by `module-info.java`; the module requires the common module
transitively. `ModuleDescriptorTest` fails the build if another package is exported or opened, or if the module
requires anything else.

## Receive path

The client runs on a `BACnetNode`, its own or one [shared with a server](../how-to/share-a-node.md). The node reads and
decodes datagrams (own-address drop, size cap, BVLC, NPDU and APDU checks: see bacnet-java-common) and hands the client:

- on a node that is not a BBMD, BBMD functions get the non-BBMD NAK (rate-limited); network-layer messages and NPDUs for a remote network are
  ignored;
- responses go to the `TransactionManager`;
- I-Am, I-Have and COV notifications go to discovery and the `CovManager`;
- confirmed requests other than ConfirmedCOVNotification are rejected; other unconfirmed services are ignored.

The receive thread never runs application code: future completions, Flow signals and diagnostic events are handed to
the callback executor. When it refuses work, `CallbackDispatcher` moves completions, `onSubscribe`, `onError` and
`onComplete` to one fallback thread, and `BoundedSubscription` drops and counts the due items. The fallback queue
accepts every completion; new operations are refused from 1000 waiting tasks. The client also hops off the thread on
which bacnet-java-common completes a transaction or a BBMD request, because bacnet-java-common completes on its own
thread when the executor refuses. Any `DecodeException` drops the datagram and raises `MALFORMED_DATAGRAM`. A
last-resort catch of `RuntimeException` keeps the thread alive (reported as "unexpected …"); the fuzz test asserts it
is never reached.

## Transactions

The client's requests go through bacnet-java-common's `TransactionManager` (matching on peer, invoke id and service;
retries; breaker; segmentation reassembly; segmented requests to devices that announce they receive them), with
bounds taken from `ClientLimits`.

## Threads and executors

| Thread | Owner | Purpose |
|---|---|---|
| receive threads (`bacnet-<n>`) | library | read the unicast socket and, on one interface, two broadcast sockets; non-blocking dispatch |
| scheduler | application if supplied, else one library daemon thread | timeouts, retries, COV renewal, discovery windows, cache sweep |
| callback executor | application if supplied, else four library daemon threads with a queue of 10000 | completions, Flow signals, diagnostic events |
| fallback (`bacnet-fallback`) | library, started on demand, ends when idle | what the callback executor refused (completions, lifecycle signals, overload events) |

`close()` shuts down only the executors the library created.


## COV

One BACnet subscription per Flow subscriber, with a process identifier from a counter that starts at a random value.
Renewal at 80 % of the lifetime (retry every 10 % of the lifetime, between 1 s and 30 s, on failure). On
`disconnect()` renewals stop and the subscriptions are kept; `connect()` re-establishes them. Cancelling the Flow
subscription sends a cancellation (best effort). `close()` cancels all and completes the subscribers.

