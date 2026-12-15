package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.support.RateLimiter;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.io.IOException;
import java.util.function.Supplier;

/**
 * What the client answers to received requests; errors and NAKs go under a rate limit.
 */
final class Replies {

    private final Supplier<Link> link;
    private final Stats stats;
    private final Diagnostics diagnostics;
    private final RateLimiter replyLimiter;

    Replies(Supplier<Link> link, Stats stats, Diagnostics diagnostics, RateLimiter replyLimiter) {
        this.link = link;
        this.stats = stats;
        this.diagnostics = diagnostics;
        this.replyLimiter = replyLimiter;
    }

    void reply(BACnetAddress to, Apdu apdu, boolean rateLimited) {
        send(Frames.unicast(to, false, apdu), to, rateLimited);
    }

    void send(byte[] datagram, BACnetAddress to, boolean rateLimited) {
        if (rateLimited && !replyLimiter.tryAcquire()) {
            stats.datagramsDropped.increment();
            diagnostics.emit(Kind.RATE_LIMITED, to, "reply rate limit");
            return;
        }
        Link t = link.get();
        if (t == null) {
            return;
        }
        try {
            t.send(datagram, to);
            stats.datagramsSent.increment();
        } catch (IOException e) {
            stats.networkErrors.increment();
            diagnostics.emit(Kind.NETWORK_ERROR, to, "reply failed: " + e.getClass().getSimpleName());
        }
    }
}
