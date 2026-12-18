package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

/**
 * Bounded device bindings. Discovered entries expire after the TTL; static entries never expire and are never changed
 * by an I-Am. When full, the least recently seen discovered entry is evicted; static entries are never evicted.
 */
final class DeviceCache {

    enum Outcome {
        NEW, REFRESHED, ADDRESS_CHANGED, STATIC_CONTRADICTED, STATIC_CONFIRMED, FULL
    }

    record Update(Outcome outcome, DiscoveredDevice previous) {
    }

    private record Entry(DiscoveredDevice device, boolean isStatic, long seenNanos) {
    }

    private final Map<Integer, Entry> entries = new HashMap<>();
    private final int max;
    private final long ttlNanos;

    DeviceCache(int max, Duration ttl) {
        this.max = max;
        this.ttlNanos = ttl.toNanos();
    }

    synchronized Update onIAm(DiscoveredDevice d) {
        long now = System.nanoTime();
        int key = d.device().instance();
        Entry current = entries.get(key);
        if (current != null && !current.isStatic() && now - current.seenNanos() > ttlNanos) {
            entries.remove(key);
            current = null;
        }
        if (current != null && current.isStatic()) {
            return new Update(current.device().address().equals(d.address())
                    ? Outcome.STATIC_CONFIRMED : Outcome.STATIC_CONTRADICTED, current.device());
        }
        if (current == null && entries.size() >= max && !evictOldest()) {
            return new Update(Outcome.FULL, null);
        }
        entries.put(key, new Entry(d, false, now));
        if (current == null) {
            return new Update(Outcome.NEW, null);
        }
        return new Update(current.device().address().equals(d.address())
                ? Outcome.REFRESHED : Outcome.ADDRESS_CHANGED, current.device());
    }

    private boolean evictOldest() {
        Integer oldestKey = null;
        long maxAge = -1;
        long now = System.nanoTime();
        for (Map.Entry<Integer, Entry> e : entries.entrySet()) {
            Entry v = e.getValue();
            long age = now - v.seenNanos();
            if (!v.isStatic() && age > maxAge) {
                maxAge = age;
                oldestKey = e.getKey();
            }
        }
        if (oldestKey == null) {
            return false;
        }
        entries.remove(oldestKey);
        return true;
    }

    /** Adds or replaces a static entry; returns {@code false} when the cache holds only static entries and is full. */
    synchronized boolean putStatic(DiscoveredDevice d) {
        int key = d.device().instance();
        if (!entries.containsKey(key) && entries.size() >= max && !evictOldest()) {
            return false;
        }
        entries.put(key, new Entry(d, true, System.nanoTime()));
        return true;
    }

    synchronized void remove(DeviceIdentifier device) {
        entries.remove(device.instance());
    }

    synchronized Optional<DiscoveredDevice> get(DeviceIdentifier device) {
        Entry e = entries.get(device.instance());
        if (e == null) {
            return Optional.empty();
        }
        if (!e.isStatic() && System.nanoTime() - e.seenNanos() > ttlNanos) {
            entries.remove(device.instance());
            return Optional.empty();
        }
        return Optional.of(e.device());
    }

    /**
     * The live entry of the device at {@code address}, for an anomaly report. A scan of the bounded cache: called only
     * for diagnostic events that passed their rate limit.
     */
    synchronized Optional<DiscoveredDevice> byAddress(BACnetAddress address) {
        long now = System.nanoTime();
        for (Entry e : entries.values()) {
            if (e.device().address().equals(address) && (e.isStatic() || now - e.seenNanos() <= ttlNanos)) {
                return Optional.of(e.device());
            }
        }
        return Optional.empty();
    }

    /** Removes expired discovered entries. */
    synchronized void sweep() {
        long now = System.nanoTime();
        Iterator<Entry> it = entries.values().iterator();
        while (it.hasNext()) {
            Entry e = it.next();
            if (!e.isStatic() && now - e.seenNanos() > ttlNanos) {
                it.remove();
            }
        }
    }

    synchronized int size() {
        return entries.size();
    }
}
