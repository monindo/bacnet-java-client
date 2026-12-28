# Diagnostic events reference

Type `com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent`, a record:

| Component | Type | Meaning |
|---|---|---|
| `time` | `Instant` | when the event occurred |
| `kind` | `DiagnosticEvent.Kind` | what happened |
| `peer` | `BACnetAddress` | the remote address involved, or `null`; also `optionalPeer()` |
| `detail` | `String` | text written by the library; network text in it is escaped and bounded; never a secret |

`Kind.severity()` gives `DEBUG`, `INFO`, `WARNING` or `ERROR`. `Kind.securityRelevant()` marks the events for an
audit log.

With `anomalyReports(true)`, the detail of a `MALFORMED_DATAGRAM`, `BVLC_LENGTH_MISMATCH`, `SERVICE_MISMATCH` or
`SEGMENTATION_FAILURE` event can end with `(report <id>)`: the id of its
[anomaly report](../how-to/report-a-protocol-anomaly.md).

The listener is a `DiagnosticListener` given to `BACnetClient.Builder.diagnosticListener(...)`. Without one, events
go to `System.Logger` `com.monindo.protocol.bacnet`. Each kind is limited to `maxDiagnosticEventsPerSecond`; the
others are counted in `eventsSuppressed`.

## Kinds raised by the client

| Kind | Severity | Security | Raised when |
|---|---|---|---|
| `STATE_CHANGED` | INFO | no | the lifecycle state changes |
| `BVLC_LENGTH_MISMATCH` | WARNING | yes | a datagram is dropped: its BVLC length differs from its size |
| `MALFORMED_DATAGRAM` | WARNING | yes | a datagram is dropped: not BACnet/IP, too large, or malformed BVLC, NPDU or APDU |
| `UNSOLICITED_RESPONSE` | DEBUG | yes | a response matches no pending transaction (late, duplicate or forged) |
| `NON_STANDARD_ENCODING` | WARNING | yes | a WriteGroup is sent in another layout than the standard one, or accepted in one |
| `SERVICE_MISMATCH` | WARNING | yes | a response has a service choice that differs from the request; dropped |
| `DEVICE_ADDRESS_CHANGED` | WARNING | yes | a known device announces itself from a new address |
| `STATIC_BINDING_CONTRADICTED` | WARNING | yes | an I-Am contradicts a static registration; the registration stays |
| `RATE_LIMITED` | WARNING | yes | inbound traffic is dropped by a rate limit (for example I-Am or event notifications) |
| `OVERLOAD` | WARNING | yes | a bound refuses a request or a subscription, or the callback executor refuses work |
| `BREAKER` | WARNING | no | the client skips a device after repeated timeouts, or tries it again |
| `UNEXPECTED_COV_NOTIFICATION` | WARNING | yes | a COV notification matches no subscription, or comes from an unexpected address |
| `COV_SUBSCRIPTION` | INFO | no | a COV subscription is created, renewed, failed or cancelled |
| `REQUEST_REJECTED` | DEBUG | no | the client rejects a confirmed request that it does not serve |
| `SEGMENTATION_FAILURE` | WARNING | yes | a segmented transfer fails (window, size, order or time limit) |
| `NETWORK_ERROR` | ERROR | no | a socket error |
| `CALLBACK_FAILURE` | ERROR | no | a subscriber or listener throws; it is isolated |
| `ROUTING_DISCARD` | WARNING | yes | the client's node routes to a virtual network, has no server, and its router discards a message; the detail says why; once per peer and reason and minute |

The enumeration has other kinds (`WRITE_ACCEPTED`, `WRITE_DENIED`, `DEVICE_CONTROL_*`, `OBJECT_MANAGEMENT_*`,
`FILE_WRITE_*`, `ALARM_ACK_*`, `NOTIFICATION_UNDELIVERED`, `SCHEDULED_WRITE_FAILED`, `TIME_SYNCHRONIZATION`,
`TIME_SYNCHRONIZATION_UNDELIVERED`, `PEER_REFUSED`). The client does not raise
them.
