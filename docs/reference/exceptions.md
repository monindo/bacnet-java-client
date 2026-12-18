# Exceptions reference

All request failures are subclasses of the sealed, checked class `com.monindo.protocol.bacnet.BACnetException`. A
failed `CompletionStage` holds one of them; `join()` and dependent stages wrap it in a `CompletionException`.
Exception messages never hold peer octets or secrets.

| Exception | Cause | Extra accessors |
|---|---|---|
| `BACnetErrorException` | the device answered with an Error PDU | `error()` (`BACnetError`: `errorClass()`, `errorCode()`), `serviceChoice()`, `firstFailedWrite()` (WritePropertyMultiple), `firstFailedElement()` (CreateObject, 1-based) |
| `BACnetRejectException` | the device rejected the request | `reason()` (`RejectReason`) |
| `BACnetAbortException` | the device or the client aborted the transaction | `reason()` (`AbortReason`), `fromServer()` (true when the device sent the Abort) |
| `BACnetTimeoutException` | no answer after all retries | `attempts()` |
| `BACnetDeviceNotFoundException` | no I-Am for the device within the resolve timeout | `device()` |
| `BACnetOverloadException` | a client bound was reached: per-device queue, total queue, subscription limits, publisher subscribers, concurrent discoveries, pending resolutions, open circuit breaker, buffer full with `OverflowPolicy.FAIL` | |
| `BACnetProtocolException` | the answer is malformed or does not match the request; the request does not fit in the maximum APDU of the device and cannot be segmented | with `anomalyReports(true)`, the message of a malformed answer ends with the id of its [anomaly report](../how-to/report-a-protocol-anomaly.md) |
| `BACnetTransportException` | the socket failed or cannot bind; BACnet/SC credentials or hub unusable | |
| `BACnetClosedException` | the client is not connected, or was disconnected while the request was pending | |

Errors that are not request failures:

| Exception | Thrown by |
|---|---|
| `IllegalArgumentException` | builders and methods, for an argument out of range (at once, not in the stage) |
| `IllegalStateException` | `Builder.build()` without a binding choice; `connect()` on a closed client |
| `NullPointerException` | a required argument is `null` |
