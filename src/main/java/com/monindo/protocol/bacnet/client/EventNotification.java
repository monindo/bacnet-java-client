package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.EventType;
import com.monindo.protocol.bacnet.NotifyType;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.TimeStamp;
import java.util.List;
import java.util.Objects;

/**
 * An event notification (ConfirmedEventNotification or UnconfirmedEventNotification) received from a device and
 * delivered to the subscribers of {@code BACnetClient.eventNotifications()}. The client checks the encoding and the
 * value ranges; it does not check that the notification matches an enrollment the application made (the device's
 * Recipient_List decides who receives notifications).
 *
 * @param source            address the notification came from
 * @param confirmed         {@code true} for a ConfirmedEventNotification (the library acknowledged it)
 * @param processIdentifier the process identifier the device was configured with (unsigned32)
 * @param initiatingDevice  the device that generated the notification
 * @param eventObject       the object whose event state changed
 * @param timeStamp         when the transition occurred, as the device reports it
 * @param notificationClass notification class of the event (unsigned32)
 * @param priority          priority 0..255 (0 is the highest)
 * @param eventType         event algorithm
 * @param messageText       message text, or {@code null} when absent or in a character set the library does not
 *                          decode
 * @param notifyType        alarm, event or acknowledgment notification
 * @param ackRequired       whether the transition needs an acknowledgment, or {@code null} when absent
 * @param fromState         previous event state, or {@code null} when absent
 * @param toState           new event state
 * @param eventValues       the {@code event-values} parameter decoded generically (constructed values keep their
 *                          context tags), empty when absent
 */
public record EventNotification(BACnetAddress source, boolean confirmed, long processIdentifier,
                                DeviceIdentifier initiatingDevice, ObjectIdentifier eventObject,
                                TimeStamp timeStamp, long notificationClass, int priority, EventType eventType,
                                String messageText, NotifyType notifyType, Boolean ackRequired,
                                EventState fromState, EventState toState, List<BACnetValue> eventValues) {

    /**
     * Checks the components, and copies the event values; {@code null} event values become an empty list.
     *
     * @throws NullPointerException     if a component that is not optional is {@code null}
     * @throws IllegalArgumentException if {@code priority} is out of range
     */
    public EventNotification {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(initiatingDevice, "initiatingDevice");
        Objects.requireNonNull(eventObject, "eventObject");
        Objects.requireNonNull(timeStamp, "timeStamp");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(notifyType, "notifyType");
        Objects.requireNonNull(toState, "toState");
        if (priority < 0 || priority > 255) {
            throw new IllegalArgumentException("priority out of range");
        }
        eventValues = eventValues == null ? List.of() : List.copyOf(eventValues);
    }
}
