package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.AlarmSummary;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.EnrollmentSummary;
import com.monindo.protocol.bacnet.EventInformation;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.apdu.AlarmEventCodec;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.EventNotification;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.support.RateLimiter;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * Alarms and events: the summaries and AcknowledgeAlarm, and the event notifications received.
 */
final class AlarmServices {

    private final RequestEngine engine;
    private final Stats stats;
    private final Diagnostics diagnostics;
    private final Replies replies;
    private final HotPublisher<EventNotification> events;
    private final RateLimiter eventLimiter;

    AlarmServices(RequestEngine engine, Stats stats, Diagnostics diagnostics, Replies replies,
                  HotPublisher<EventNotification> events, RateLimiter eventLimiter) {
        this.engine = engine;
        this.stats = stats;
        this.diagnostics = diagnostics;
        this.replies = replies;
        this.events = events;
        this.eventLimiter = eventLimiter;
    }

    HotPublisher<EventNotification> publisher() {
        return events;
    }

    CompletionStage<EventInformation> getEventInformation(DeviceIdentifier device,
                                                                 ObjectIdentifier lastReceived) {
        return engine.request(device, ServiceChoice.GET_EVENT_INFORMATION,
                d -> AlarmEventCodec.encodeGetEventInformation(lastReceived),
                RequestEngine.complexAck("GetEventInformation",
                        (d, params) -> AlarmEventCodec.decodeGetEventInformationAck(params, engine.decodeLimits())));
    }

    CompletionStage<List<AlarmSummary>> getAlarmSummary(DeviceIdentifier device) {
        return engine.request(device, ServiceChoice.GET_ALARM_SUMMARY, d -> new byte[0],
                RequestEngine.complexAck("GetAlarmSummary",
                        (d, params) -> AlarmEventCodec.decodeGetAlarmSummaryAck(params, engine.decodeLimits())));
    }

    CompletionStage<List<EnrollmentSummary>> getEnrollmentSummary(DeviceIdentifier device,
                                                                         EnrollmentFilter filter) {
        Objects.requireNonNull(filter, "filter");
        return engine.request(device, ServiceChoice.GET_ENROLLMENT_SUMMARY,
                d -> AlarmEventCodec.encodeGetEnrollmentSummary(filter, engine.capacity(d)),
                RequestEngine.complexAck("GetEnrollmentSummary",
                        (d, params) -> AlarmEventCodec.decodeGetEnrollmentSummaryAck(params, engine.decodeLimits())));
    }

    CompletionStage<Void> acknowledgeAlarm(DeviceIdentifier device, long processId,
                                                  ObjectIdentifier eventObject, EventState stateAcknowledged,
                                                  TimeStamp timeStamp, String source,
                                                  TimeStamp timeOfAcknowledgment) {
        RequestEngine.checkRange(processId, 0, RequestEngine.UNSIGNED32_MAX, "process identifier");
        Objects.requireNonNull(eventObject, "eventObject");
        Objects.requireNonNull(stateAcknowledged, "stateAcknowledged");
        Objects.requireNonNull(timeStamp, "timeStamp");
        BACnetValue.CharacterString src = BACnetValue.CharacterString.of(Objects.requireNonNull(source, "source"));
        Objects.requireNonNull(timeOfAcknowledgment, "timeOfAcknowledgment");
        return engine.request(device, ServiceChoice.ACKNOWLEDGE_ALARM,
                d -> AlarmEventCodec.encodeAcknowledgeAlarm(processId, eventObject, stateAcknowledged, timeStamp,
                        src, timeOfAcknowledgment, engine.capacity(d)),
                RequestEngine.simpleAck(null));
    }

    /**
     * A ConfirmedEventNotification while the application listens: over the rate limit it is dropped unanswered (the
     * device retries), malformed it is rejected, otherwise it is published and then acknowledged.
     */
    void onConfirmed(BACnetAddress source, Apdu.ConfirmedRequest c) {
        if (!eventLimiter.tryAcquire()) {
            stats.eventNotificationsDropped.increment();
            drop(Kind.RATE_LIMITED, source, "event notification rate limit");
            return;
        }
        AlarmEventCodec.EventNotificationData n;
        try {
            n = AlarmEventCodec.decodeEventNotification(c.parameters(), engine.decodeLimits());
        } catch (DecodeException e) {
            stats.eventNotificationsDropped.increment();
            drop(Kind.MALFORMED_DATAGRAM, source, "ConfirmedEventNotification: " + e.getMessage());
            replies.reply(source, new Apdu.Reject(c.invokeId(), (int) e.rejectReason().value()), true);
            return;
        }
        publishEvent(source, n, true);
        replies.reply(source, new Apdu.SimpleAck(c.invokeId(), c.serviceChoice()), false);
    }

    /** An UnconfirmedEventNotification: ignored while nobody listens, rate-limited, then published. */
    void onUnconfirmed(BACnetAddress source, byte[] parameters) throws DecodeException {
        if (events.subscriberCount() == 0) {
            return;
        }
        if (!eventLimiter.tryAcquire()) {
            stats.eventNotificationsDropped.increment();
            drop(Kind.RATE_LIMITED, source, "event notification rate limit");
            return;
        }
        AlarmEventCodec.EventNotificationData n;
        try {
            n = AlarmEventCodec.decodeEventNotification(parameters, engine.decodeLimits());
        } catch (DecodeException e) {
            stats.eventNotificationsDropped.increment();
            throw e;
        }
        publishEvent(source, n, false);
    }

    void publishEvent(BACnetAddress source, AlarmEventCodec.EventNotificationData n, boolean confirmed) {
        stats.eventNotifications.increment();
        events.publish(new EventNotification(source, confirmed, n.processId(),
                DeviceIdentifier.of(n.initiatingDevice().instance()), n.eventObject(), n.timeStamp(),
                n.notificationClass(), n.priority(), n.eventType(),
                n.messageText() == null ? null : n.messageText().text(), n.notifyType(), n.ackRequired(),
                n.fromState(), n.toState(), n.eventValues()));
    }

    private void drop(Kind kind, BACnetAddress peer, String detail) {
        stats.datagramsDropped.increment();
        diagnostics.emit(kind, peer, detail);
    }
}
