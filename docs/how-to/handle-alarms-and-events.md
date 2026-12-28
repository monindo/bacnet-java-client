# Handle alarms and events

Use this guide to receive event notifications, to list the active alarms of a device, and to acknowledge them.

## Receive event notifications

1. Configure the device. A Notification Class object in the device has a Recipient_List. Add the address or the
   device instance of your client to it. The library does not do this for you.
2. Subscribe to `eventNotifications()`:

   ```java
   client.eventNotifications().subscribe(new Flow.Subscriber<>() {
       public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
       public void onNext(EventNotification n) {
           System.out.println(n.initiatingDevice() + " " + n.eventObject() + " "
                   + n.fromState() + " -> " + n.toState() + " " + n.messageText());
       }
       public void onError(Throwable t) { }
       public void onComplete() { }
   });
   ```

3. Keep the subscription for the life of the application. The client accepts notifications only while the publisher
   has a subscriber:

   - With no subscriber, the client rejects a confirmed notification. The device then knows that the notification
     was not delivered.
   - With no subscriber, the client ignores an unconfirmed notification.
   - On a node that the client shares with a server, the server can take the notifications too, for example for an
     Event Log. The server then answers the confirmed ones, also when the client has no subscriber.

The client accepts at most `maxEventNotificationsPerSecond` notifications (100 by default). It drops the others
without an answer, so the device sends a confirmed notification again.

`fromState()`, `ackRequired()` and `messageText()` can be `null`. `eventValues()` holds the event values as
generic decoded values. Constructed values keep their context tags.

Not each notification is an alarm. An alert comes from an Alert Enrollment object: its event type is `EXTENDED`, both
states are `NORMAL`, and nobody acknowledges it. A notification can also come through a forwarder: `initiatingDevice()` is
the device that detected the event. Acknowledge the alarm at that device.

> **Caution:** BACnet/IP does not authenticate notifications. Any host that reaches the port can send one. Before
> you act on an alarm, confirm it with `getEventInformation`.

## List the active events of a device

GetEventInformation returns one page. Ask for the next page while `moreEvents()` is true:

```java
List<EventSummary> all = new ArrayList<>();
EventInformation page = client.getEventInformation(device).toCompletableFuture().join();
all.addAll(page.summaries());
while (page.moreEvents() && !page.summaries().isEmpty()) {
    ObjectIdentifier last = page.summaries().get(page.summaries().size() - 1).object();
    page = client.getEventInformation(device, last).toCompletableFuture().join();
    all.addAll(page.summaries());
}
```

The client does not ask for the next pages by itself.

For an old device that does not support GetEventInformation, use `getAlarmSummary(device)`. The standard deprecates
this service.

## Acknowledge an alarm

```java
EventInformation page = client.getEventInformation(device).toCompletableFuture().join();
for (EventSummary s : page.summaries()) {
    if (!s.acknowledgedTransitions().toOffnormal() && !EventState.NORMAL.equals(s.eventState())) {
        client.acknowledgeAlarm(device, 1, s.object(), s.eventState(), s.eventTimeStamps().get(0),
                "operator", new TimeStamp.OfSequenceNumber(0)).toCompletableFuture().join();
    }
}
```

The parameters are:

| Parameter | Value |
|---|---|
| `processId` | the acknowledging process identifier, 0..4294967295 |
| `eventObject` | the object of the event |
| `stateAcknowledged` | the event state that you acknowledge |
| `timeStamp` | the time stamp of the transition that you acknowledge, from the notification or the summary |
| `source` | who acknowledges: an operator or process name |
| `timeOfAcknowledgment` | when you acknowledged |

The device refuses an acknowledgment with a wrong time stamp (`BACnetErrorException`).

## List the event enrollments

```java
List<EnrollmentSummary> enrollments = client.getEnrollmentSummary(device,
        EnrollmentFilter.all().withEventState(EnrollmentFilter.EventStateFilter.ACTIVE))
        .toCompletableFuture().join();
```

`EnrollmentFilter.all()` returns every enrollment. Add filters with the `with...` methods: acknowledgment state,
recipient, event state, event type, priority range and notification class.

## Related

- [Client API reference](../reference/client-api.md#alarms-and-events)
- [Security model](../explanation/security.md)
