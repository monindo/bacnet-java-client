# COV subscriptions

This page explains how the client keeps COV subscriptions alive, and how it decides which notifications to deliver.

## Why a publisher, and why one subscription for each subscriber

`subscribeCov` returns a `java.util.concurrent.Flow.Publisher`. Flow is in the JDK, so the library needs no reactive
library, and Reactor, RxJava and Mutiny can adapt it.

The publisher is cold: each Flow subscriber makes its own subscription in the device, with its own process
identifier. Two consumers do not share one subscription, so the cancel of one consumer cannot stop the
notifications of the other. The cost is more subscriptions in the device. If this cost is too high, subscribe once
and distribute the notifications in your application.

## Always a finite lifetime

BACnet allows a subscription without a lifetime. The client never uses one. A device keeps a subscription with no
lifetime until it restarts, also after the client is gone. Over time, these dead subscriptions fill the small
subscription table of the device.

So each subscription has a lifetime from 10 s to 1 day (5 min by default), and the client renews it at 80 % of the
lifetime. If a renewal fails, the client tries again every 10 % of the lifetime (between 1 s and 30 s) and reports
`COV_SUBSCRIPTION` events. The subscriber sees no error for a renewal failure: the client keeps trying.

## Disconnect and reconnect

On `disconnect()`, the client stops the renewals and keeps the subscriptions. On the next `connect()`, it subscribes
again in the devices. A short network failure therefore does not end your Flow subscriptions.

On `close()`, the client cancels all subscriptions in the devices (best effort) and completes the subscribers.

## Which notifications are delivered

A notification is delivered only when it matches a subscription that this client holds:

- the process identifier,
- the initiating device,
- the monitored object, and
- the address of the subscribed device.

A notification that does not match is dropped, counted in `covNotificationsDropped`, and reported as
`UNEXPECTED_COV_NOTIFICATION`. This prevents a host on the network from injecting values into your application with
a forged notification, unless it also knows the process identifier and sends from the address of the device. The
process identifiers come from a counter that starts at a random value.

A confirmed notification is acknowledged by the client; the field `confirmed()` tells you which kind came.

## Back-pressure

The subscriber asks for notifications with `request(n)`. The client keeps the notifications not yet requested in a
bounded buffer. When the buffer is full, the overflow policy decides:

- `DROP_OLDEST` keeps the subscription and loses old values. For COV this is usually correct: the newest value is
  the one that counts.
- `FAIL` ends the subscription with `BACnetOverloadException`. Use it when each value counts, for example for an
  audit.

The bound protects the client: a slow subscriber cannot make the client keep an unlimited number of notifications.
