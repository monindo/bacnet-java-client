# Architecture and threads

This page explains how the client is built, which threads it uses, and why. For the internal design record, see
[architecture](../bacnet/architecture.md).

## Two layers, one public package

The client has a small public API and an internal implementation:

- `com.monindo.protocol.bacnet.client` is the only exported package. It holds `BACnetClient`, its builder and the
  records and options of the API.
- `com.monindo.protocol.bacnet.client.internal` holds the implementation: the device cache, the COV manager and the
  Flow publishers. The module system hides it.
- bacnet-java-common supplies the rest: the value types, the codecs, the BACnet/IP and BACnet/SC transports, and the
  transaction state machine. The client module requires it transitively, so your code sees its public types.

The library has no runtime dependency other than bacnet-java-common and the JDK: no logging framework, no Netty, no
Spring. This keeps the attack surface and the update work small. To use a framework, wrap the client in your
application (see [Spring Boot integration](../bacnet/spring-boot-integration.md)).

## Why every operation is asynchronous

BACnet devices are slow: a small controller can need a second to answer, and a lost datagram costs a full APDU
timeout. A blocking API would need one thread for each request in flight. The client instead returns a
`CompletionStage` and keeps no thread per request. A gateway can then have hundreds of requests in flight with a few
threads.

You can still block: call `Blocking.await(stage, timeout)` from your own thread. Do not do it from a callback of the
client.

## Three roles of threads

| Thread | Work | Owner |
|---|---|---|
| receive threads | read the sockets, decode datagrams, match them | the client, or the node it shares |
| scheduler | timeouts, retries, COV renewal, discovery windows, cache sweep | the client, or your application |
| callback executor | completes stages, sends Flow signals, delivers diagnostic events | the client, or your application |

The receive thread never runs your code. It gives each completion and each signal to the callback executor. So, a
slow callback cannot stop the reception of datagrams, and a hostile peer cannot use your callback to block the
client.

## When the callback executor is full

A bounded executor refuses work when its queue is full. The client then still does not use the receive thread:

- A stage completes on one fallback thread that the client owns. The result does not change.
- The client drops the Flow items that are due and counts them. The subscription stays active and receives the later
  items. `onSubscribe`, `onError` and `onComplete` are not dropped: they run on the fallback thread.
- The client reports an `OVERLOAD` event on the fallback thread.

Stages that are already pending cannot be dropped, so the fallback thread always accepts them. To limit its queue, the
client refuses new operations with `BACnetOverloadException` while 1000 tasks wait. A callback that blocks the
fallback thread delays the stages behind it.

This protection needs an executor that returns from `execute` at once and never runs the task on the calling thread.
Do not supply a direct executor or a `ThreadPoolExecutor.CallerRunsPolicy`.

## Helpers

`readObjectList`, `readBatch` and `monitor` use the same requests and subscriptions as your own calls. So, the
queues, the circuit breaker and the limits apply to them. They add no thread and do not block one. A monitor schedules
its next read on the scheduler only after the previous read ends. When the callback executor refuses a monitor
update, the client drops it, and the next read or notification sends the value again.

## Callback threads

The callback executor that the client makes has four threads and a bounded queue (10000 tasks). A slow callback holds
one thread and the others continue. The signals of one Flow subscriber stay in order with any executor. Diagnostic
events also stay in order. The completions of different requests can run at the same time, so make shared state
thread-safe.

## Ownership of resources

The client shuts down only what it made. An executor that you supply stays yours: `close()` does not shut it down.
This lets many clients, or a framework, share one executor.

## Lifecycle

```
NEW --connect()--> CONNECTED --disconnect()--> DISCONNECTED --connect()--> CONNECTED
any state --close()--> CLOSED
```

`build()` does not open a socket, so you can make a client during configuration and connect it later. `disconnect()`
keeps the COV subscriptions, so a network restart does not lose them. `close()` is final, because it releases the
threads.
