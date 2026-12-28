# Requests and transactions

This page explains what happens between a call such as `readProperty` and the completion of its stage.

## From a call to a datagram

1. The client resolves the device instance to an address: from the cache, or with a Who-Is for that instance (see
   [Device addressing](device-addressing.md)).
2. It encodes the request. If the request is larger than the maximum APDU of the device, it checks whether it can
   send segments (see below).
3. It gives the request to the transaction manager of bacnet-java-common. The manager takes an invoke id and sends the
   datagram.
4. The manager waits for the answer, and sends the request again after each APDU timeout, up to the number of
   retries.
5. The answer completes the stage on the callback executor.

## Matching answers

A device answers with the invoke id of the request. The invoke id has only 8 bits, and any host on the network can
send a datagram. So the client accepts an answer only when three things agree:

- the address of the peer,
- the invoke id, and
- the service choice.

An answer that matches no transaction is dropped and counted (`unsolicitedResponses`). An answer with the wrong
service is dropped and reported (`SERVICE_MISMATCH`). This makes a forged or late answer much harder to inject.

## A bounded time

Each stage completes once, within APDU timeout × (retries + 1). In a segmented answer, the client waits at most four
segment timeouts for each next segment. With
the defaults (3 s, 3 retries), a request to a dead device fails after 12 s with `BACnetTimeoutException`.

This bound is a design rule: a caller never waits forever, and the client never keeps a transaction forever.

## Queues and the circuit breaker

The client limits the requests in flight: 8 to each device and 512 in total by default. Other requests wait in a
queue for each device (64 places). All the queues together hold 4096 requests by default. When the queue of the
device is full, or the total is reached, a new request that must wait fails at once with `BACnetOverloadException`.

Why limit the requests to a device? Small controllers have few transaction slots. When a client sends too many
requests, the device aborts some or stops answering. The limit keeps the load in a range that the device can do.

After 5 timeouts in sequence, the circuit breaker opens for that device for 30 s. Requests then fail at once. This
prevents a dead device from filling the queues and delaying the requests to other devices. After the open time, the
client tries again; the next timeout opens the breaker again at once.

## Segmentation

An APDU is at most 1476 octets on BACnet/IP. A longer message goes in segments, with a window of segments for each
acknowledgment.

- **Answers.** The client receives segmented answers. It accepts at most `maxSegmentsAccepted` segments (64) of
  `maxApduLengthAccepted` octets (1476), so a reassembled answer is at most 94464 octets. A larger answer gets an
  Abort buffer-overflow. This bound stops a device from making the client use a large quantity of memory.
- **Requests.** The client sends a segmented request only when the I-Am of the device announces that it receives
  segments. Otherwise, a request that does not fit in one APDU fails with `BACnetProtocolException` before it is
  sent. A device registered with `registerDevice` has unknown segmentation, so the client does not send segments to
  it.

## Cancellation

`toCompletableFuture().cancel(...)` releases the transaction in the client at once. It does not send anything to the
device. The request can already be in the device, so a cancelled write can still be applied.

## Unconfirmed services

Who-Is, Who-Has and TimeSynchronization are unconfirmed: the device does not answer them with an ACK. Their stages
complete when the datagram is sent, or when the collection window ends. They have no retries.
