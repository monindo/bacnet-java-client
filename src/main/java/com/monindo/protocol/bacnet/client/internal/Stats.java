package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.client.StatisticsSnapshot;
import java.util.concurrent.atomic.LongAdder;

/** Client counters (thread-safe). */
final class Stats {
    final LongAdder requests = new LongAdder();
    final LongAdder successes = new LongAdder();
    final LongAdder failures = new LongAdder();
    final LongAdder timeouts = new LongAdder();
    final LongAdder retries = new LongAdder();
    final LongAdder overloadRejections = new LongAdder();
    final LongAdder covNotifications = new LongAdder();
    final LongAdder covNotificationsDropped = new LongAdder();
    final LongAdder devicesDiscovered = new LongAdder();
    final LongAdder datagramsReceived = new LongAdder();
    final LongAdder datagramsSent = new LongAdder();
    final LongAdder datagramsDropped = new LongAdder();
    final LongAdder unsolicitedResponses = new LongAdder();
    final LongAdder networkErrors = new LongAdder();
    final LongAdder eventsSuppressed = new LongAdder();
    final LongAdder listenerFailures = new LongAdder();
    final LongAdder eventNotifications = new LongAdder();
    final LongAdder eventNotificationsDropped = new LongAdder();

    StatisticsSnapshot snapshot(long activeTransactions, long queued, long activeSubscriptions, long cachedDevices) {
        return new StatisticsSnapshot(requests.sum(), successes.sum(), failures.sum(), timeouts.sum(), retries.sum(),
                overloadRejections.sum(), activeTransactions, queued, activeSubscriptions, covNotifications.sum(),
                covNotificationsDropped.sum(), devicesDiscovered.sum(), cachedDevices, datagramsReceived.sum(),
                datagramsSent.sum(), datagramsDropped.sum(), unsolicitedResponses.sum(), networkErrors.sum(),
                eventsSuppressed.sum(), listenerFailures.sum(), eventNotifications.sum(),
                eventNotificationsDropped.sum());
    }
}
