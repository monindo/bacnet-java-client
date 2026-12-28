# Statistics reference

`BACnetClient.statistics()` returns a `StatisticsSnapshot` record. Counters start at 0 when the client is built and
only increase. Gauges give the current value.

| Field | Kind | Meaning |
|---|---|---|
| `requests` | counter | confirmed requests submitted |
| `successes` | counter | confirmed requests answered with an ACK |
| `failures` | counter | confirmed requests answered with Error, Reject or Abort, or failed locally |
| `timeouts` | counter | confirmed requests that timed out |
| `retries` | counter | retransmissions |
| `overloadRejections` | counter | requests or subscriptions refused by a bound; discovered devices, received messages and monitor updates dropped because the callback executor refused them |
| `activeTransactions` | gauge | confirmed requests in flight |
| `queuedRequests` | gauge | requests that wait for a free slot, all devices together |
| `activeSubscriptions` | gauge | COV subscriptions held |
| `covNotifications` | counter | COV notifications delivered |
| `covNotificationsDropped` | counter | COV notifications dropped: no match, wrong source, buffer overflow, callback executor full; monitor updates dropped by a full buffer |
| `devicesDiscovered` | counter | I-Am messages accepted |
| `cachedDevices` | gauge | devices in the cache |
| `datagramsReceived` | counter | datagrams received |
| `datagramsSent` | counter | datagrams sent |
| `datagramsDropped` | counter | datagrams dropped: malformed, wrong length, own broadcast, rate limit, a confirmed request received in a broadcast |
| `unsolicitedResponses` | counter | responses that match no transaction |
| `networkErrors` | counter | socket errors |
| `eventsSuppressed` | counter | diagnostic events not delivered because of the per-kind rate limit |
| `listenerFailures` | counter | exceptions thrown by listeners or Flow subscribers |
| `eventNotifications` | counter | event notifications delivered to `eventNotifications()` subscribers |
| `eventNotificationsDropped` | counter | event notifications dropped: rate limit, malformed, buffer overflow, callback executor full |
