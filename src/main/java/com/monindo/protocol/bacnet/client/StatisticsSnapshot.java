package com.monindo.protocol.bacnet.client;

/**
 * Counters since the client was built, and current gauges. Read with {@code BACnetClient.statistics()}; cheap enough
 * to poll for a metrics registry.
 *
 * @param requests              confirmed requests submitted
 * @param successes             confirmed requests answered with an ACK
 * @param failures              confirmed requests answered with Error, Reject or Abort, or failed locally
 * @param timeouts              confirmed requests that timed out
 * @param retries               retransmissions
 * @param overloadRejections    requests or subscriptions refused by a bound; discovered devices and received
 *                              messages dropped because the callback executor refused them
 * @param activeTransactions    gauge: confirmed requests in flight
 * @param queuedRequests        gauge: requests waiting for a free slot, all devices together
 * @param activeSubscriptions   gauge: COV subscriptions held
 * @param covNotifications      COV notifications delivered
 * @param covNotificationsDropped COV notifications dropped (no match, wrong source, buffer
 *                              overflow, callback executor full)
 * @param devicesDiscovered     I-Am messages accepted
 * @param cachedDevices         gauge: devices in the cache
 * @param datagramsReceived     datagrams received
 * @param datagramsSent         datagrams sent
 * @param datagramsDropped      datagrams dropped (malformed, wrong length, own broadcast, rate limit, a confirmed
 *                             request received in a broadcast)
 * @param unsolicitedResponses  responses matching no transaction
 * @param networkErrors         socket errors
 * @param eventsSuppressed      diagnostic events not delivered because of the per-kind rate limit
 * @param listenerFailures      exceptions thrown by listeners or Flow subscribers
 * @param eventNotifications    event notifications delivered to {@code eventNotifications()} subscribers
 * @param eventNotificationsDropped event notifications dropped (rate limit, malformed, buffer overflow,
 *                                  callback executor full)
 */
public record StatisticsSnapshot(long requests, long successes, long failures, long timeouts, long retries,
                                 long overloadRejections, long activeTransactions, long queuedRequests,
                                 long activeSubscriptions, long covNotifications, long covNotificationsDropped,
                                 long devicesDiscovered, long cachedDevices, long datagramsReceived,
                                 long datagramsSent, long datagramsDropped, long unsolicitedResponses,
                                 long networkErrors, long eventsSuppressed, long listenerFailures,
                                 long eventNotifications, long eventNotificationsDropped) {
}
