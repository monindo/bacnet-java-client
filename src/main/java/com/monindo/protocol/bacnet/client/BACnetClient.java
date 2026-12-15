package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import java.util.concurrent.CompletableFuture;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import com.monindo.protocol.bacnet.type.COVSubscriptionSpecification;
import com.monindo.protocol.bacnet.type.AuthResponse;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.AlarmSummary;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.EnrollmentSummary;
import com.monindo.protocol.bacnet.EventInformation;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.FileRecordResult;
import com.monindo.protocol.bacnet.FileStreamResult;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.RouterAnnouncement;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.SecureConnect;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.WriteAccessSpecification;

import com.monindo.protocol.bacnet.client.internal.ClientConfig;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.node.internal.DeviceIdentity;
import com.monindo.protocol.bacnet.client.internal.DefaultBACnetClient;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticListener;
import com.monindo.protocol.bacnet.client.StatisticsSnapshot;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;

/**
 * BACnet/IP client: discovery, property reads and writes, ReadRange, file access, object creation and deletion,
 * alarms and events, device management, COV subscriptions.
 *
 * <p>Every operation is asynchronous. A returned stage completes exactly once, within a bounded time (APDU timeout
 * × (retries + 1), plus the segment timeout for segmented answers), on the callback executor, or on a library fallback
 * thread when that executor refuses it. Cancelling it with
 * {@code toCompletableFuture().cancel(..)} releases the transaction; the request may already have reached the device.
 * Failures are {@link com.monindo.protocol.bacnet.BACnetException BACnetException} subclasses.
 *
 * <p><b>Threads and ownership.</b> The client uses one receive thread (from the {@link Builder#threadFactory}), a
 * scheduler for timeouts, retries, COV renewal and cache expiry, and a callback executor for completions,
 * notifications and diagnostic events. Executors given to the builder are owned by the application and are never shut
 * down by the client; executors the client creates itself are shut down by {@link #close()}.
 *
 * <p><b>Lifecycle.</b> {@link #connect()} binds the UDP socket; {@link #disconnect()} closes it and fails pending
 * requests (COV subscriptions are kept and re-established on the next connect); {@link #close()} releases everything
 * and is terminal. See {@link ClientState}.
 */
public interface BACnetClient extends AutoCloseable {

    /** A new builder. */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Binds the UDP socket and starts receiving. Idempotent while connected.
     *
     * @throws BACnetTransportException if the socket cannot be bound
     * @throws IllegalStateException    if the client is closed
     */
    void connect() throws BACnetTransportException;

    /** Closes the socket and fails every pending request with {@link com.monindo.protocol.bacnet.BACnetClosedException BACnetClosedException}. Idempotent. */
    void disconnect();

    /** Releases every resource; terminal. Idempotent. Never shuts down an application-owned executor. */
    @Override
    void close();

    boolean isConnected();

    ClientState getState();

    /** Statistics since the client was built. */
    StatisticsSnapshot statistics();

    // ---- discovery --------------------------------------------------------------------------------------------

    /** Broadcasts a Who-Is and collects the I-Am answers received during {@code window}. */
    CompletionStage<List<DiscoveredDevice>> discover(Duration window);

    /** Broadcasts a Who-Is limited to instances {@code low..high} and collects the answers during {@code window}. */
    CompletionStage<List<DiscoveredDevice>> discover(int lowInstance, int highInstance, Duration window);

    /**
     * Broadcasts a Who-Is for the devices of one remote network and collects their answers during {@code window}.
     * Routers forward it: the other networks do not receive it.
     *
     * @param network 1..65534
     */
    CompletionStage<List<DiscoveredDevice>> discoverNetwork(int network, Duration window);

    /**
     * Asks which routers are on the local network and what they reach (Who-Is-Router-To-Network), and collects the
     * answers during {@code window}: at most 64 routers, with 1024 networks each.
     */
    CompletionStage<List<RouterAnnouncement>> discoverRouters(Duration window);

    /**
     * Asks the other devices for the number of the local network (What-Is-Network-Number). The result is empty when
     * none answers during {@code window}. {@code BACnetNode.networkNumber()} gives what the node itself knows.
     */
    CompletionStage<Optional<NetworkNumber>> discoverNetworkNumber(Duration window);

    /** Broadcasts a Who-Has for an object identifier and collects the I-Have answers during {@code window}. */
    CompletionStage<List<ObjectLocation>> whoHas(ObjectIdentifier object, Duration window);

    /** Broadcasts a Who-Has for an object name and collects the I-Have answers during {@code window}. */
    CompletionStage<List<ObjectLocation>> whoHas(String objectName, Duration window);

    /**
     * Hot publisher of every I-Am accepted by the client (solicited or not). Each subscriber has a bounded buffer
     * ({@link ClientLimits#notificationBufferSize()}, {@link ClientLimits#overflowPolicy()}).
     */
    Flow.Publisher<DiscoveredDevice> discoveredDevices();

    /**
     * Hot publisher of the event notifications (ConfirmedEventNotification and UnconfirmedEventNotification) that
     * devices send to this client; which devices send them is configured in the devices (Notification Class
     * Recipient_List), not by the library. Each subscriber has a bounded buffer
     * ({@link ClientLimits#notificationBufferSize()}, {@link ClientLimits#overflowPolicy()}) and the intake is
     * rate-limited ({@link ClientLimits#maxEventNotificationsPerSecond()}).
     *
     * <p>The client accepts event notifications only while this publisher has at least one subscriber: a
     * ConfirmedEventNotification is acknowledged after it has been handed to the subscribers, and is rejected
     * (unrecognized service) when nobody listens, so the device knows it was not delivered. Unconfirmed ones are
     * ignored when nobody listens.
     */
    Flow.Publisher<EventNotification> eventNotifications();

    /** The cached binding of a device, if any. */
    Optional<DiscoveredDevice> knownDevice(DeviceIdentifier device);

    /**
     * Binds a device to an address without discovery (devices on another subnet, configured SCADA devices). A static
     * binding never expires and an I-Am never overrides it; a contradicting I-Am is reported as a diagnostic event.
     *
     * @param maxApduLength largest APDU the device accepts (50, 128, 206, 480, 1024 or 1476)
     */
    void registerDevice(DeviceIdentifier device, BACnetAddress address, int maxApduLength);

    /** Same as {@link #registerDevice(DeviceIdentifier, BACnetAddress, int)} with 1476. */
    default void registerDevice(DeviceIdentifier device, BACnetAddress address) {
        registerDevice(device, address, 1476);
    }

    /** Removes a static or discovered binding. */
    void forgetDevice(DeviceIdentifier device);

    /** The device's binding: from the cache, or by a Who-Is limited to its instance. */
    CompletionStage<DiscoveredDevice> resolve(DeviceIdentifier device);

    // ---- property services ------------------------------------------------------------------------------------

    /**
     * ReadProperty. A property holding exactly one value gives that value; a whole array or list gives a
     * {@link BACnetValue.ValueList}.
     */
    CompletionStage<BACnetValue> readProperty(DeviceIdentifier device, ObjectIdentifier object,
                                              PropertyReference property);

    /** ReadProperty of a whole property. */
    default CompletionStage<BACnetValue> readProperty(DeviceIdentifier device, ObjectIdentifier object,
                                                      PropertyIdentifier property) {
        return readProperty(device, object, PropertyReference.of(property));
    }

    /**
     * ReadPropertyMultiple. Results come in request order (one per reference; a special identifier such as ALL
     * expands to one per property the device returns), each with a value or its own error.
     */
    CompletionStage<List<PropertyResult>> readPropertyMultiple(DeviceIdentifier device,
                                                               List<ReadAccessSpecification> specifications);

    /**
     * The objects of a device: its whole Object_List, in order, without duplicates. When the device cannot send the
     * list in one answer, it is read element by element. A list that changes during such a read is not detected (an
     * element that no longer exists fails the operation).
     *
     * <p>Fails with {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException} when the list
     * is longer than {@link ClientLimits#maxObjectListSize()} or too many such operations run.
     */
    CompletionStage<List<ObjectIdentifier>> readObjectList(DeviceIdentifier device);

    /**
     * Reads many properties: split into several ReadPropertyMultiple requests, or into ReadProperty requests when the
     * device cannot answer those. The result has one entry per property, in request order, each with a value or the
     * error of the device. Any other failure fails the whole operation: there is no partial result.
     *
     * <p>Fails with {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException} for more than
     * {@link ClientLimits#maxBatchReferences()} properties or when too many such operations run.
     *
     * @throws IllegalArgumentException for an empty list, or for the properties ALL, REQUIRED and OPTIONAL
     */
    CompletionStage<List<PropertyResult>> readBatch(DeviceIdentifier device,
                                                    List<ReadAccessSpecification> specifications);

    /**
     * Cold publisher of the value of one property. Each {@link Flow.Subscriber} gets a COV subscription; when the
     * device does not accept it, the client polls instead. An update is published when the value, or the kind of
     * failure, changes. With COV, the client also reads the value once per subscription lifetime. A closed client or
     * an unknown device at subscription time ends the subscriber with {@code onError}; later failures are updates.
     * {@link #close()} completes the subscribers.
     *
     * @throws IllegalArgumentException for ALL, REQUIRED or OPTIONAL, or when the COV options name another property
     */
    Flow.Publisher<ValueUpdate> monitor(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                        MonitorOptions options);

    /** WriteProperty at an explicit priority (commandable properties) . */
    CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                        BACnetValue value, Priority priority);

    /** WriteProperty at the client's default priority ({@link Builder#defaultWritePriority}, 16 unless set). */
    CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                        BACnetValue value);

    /** Relinquishes a command: writes NULL at {@code priority}. The priority is never implicit. */
    default CompletionStage<Void> relinquish(DeviceIdentifier device, ObjectIdentifier object,
                                             PropertyIdentifier property, Priority priority) {
        Objects.requireNonNull(priority, "priority");
        return writeProperty(device, object, PropertyReference.of(property), BACnetValue.Null.INSTANCE, priority);
    }

    /**
     * WritePropertyMultiple. A value without a priority is written at the client's default priority. On failure the
     * stage fails with a {@link com.monindo.protocol.bacnet.BACnetErrorException BACnetErrorException} naming the first failed write; earlier writes stay applied.
     */
    CompletionStage<Void> writePropertyMultiple(DeviceIdentifier device, List<WriteAccessSpecification> specifications);

    /**
     * ReadRange: part of a list property, typically the log buffer of a trend log. The ACK must name the object and
     * property requested. Items come back as decoded elements, not split into items (see {@link ReadRangeResult}).
     *
     * @param range {@link RangeSpec#all()} for the whole list, or a position, sequence-number or time range
     */
    CompletionStage<ReadRangeResult> readRange(DeviceIdentifier device, ObjectIdentifier object,
                                               PropertyReference property, RangeSpec range);

    // ---- file access --------------------------------------------------------------------------------------------

    /**
     * AtomicReadFile with stream access: up to {@code count} octets from {@code startPosition}. The device may return
     * fewer; {@link FileStreamResult#endOfFile()} tells whether the data reaches the end of the file.
     *
     * @param file          a File object
     * @param startPosition first octet, 0 or more
     * @param count         octets requested, 0..4294967295
     * @throws IllegalArgumentException if {@code file} is not a File object or a value is out of range
     */
    CompletionStage<FileStreamResult> atomicReadFile(DeviceIdentifier device, ObjectIdentifier file,
                                                     long startPosition, long count);

    /** AtomicReadFile with record access: up to {@code count} records from {@code startRecord} (0 or more). */
    CompletionStage<FileRecordResult> atomicReadFileRecords(DeviceIdentifier device, ObjectIdentifier file,
                                                            long startRecord, long count);

    /**
     * AtomicWriteFile with stream access. Data larger than one APDU of the device are sent in segments when the
     * device announces that it receives them (see {@link ClientLimits#maxSegmentsAccepted()}); otherwise they must fit
     * in one APDU.
     *
     * @param startPosition first octet to write, or -1 to append
     * @param data          the octets; copied
     * @return the stage of the position where the device wrote the data
     */
    CompletionStage<Long> atomicWriteFile(DeviceIdentifier device, ObjectIdentifier file, long startPosition,
                                          byte[] data);

    /**
     * AtomicWriteFile with record access, from {@code startRecord} (-1 appends). The records are copied; they must fit
     * in one APDU of the device, or in segments as for {@link #atomicWriteFile}.
     *
     * @return the stage of the record number where the device wrote the first record
     */
    CompletionStage<Long> atomicWriteFileRecords(DeviceIdentifier device, ObjectIdentifier file, long startRecord,
                                                 List<byte[]> records);

    // ---- object management --------------------------------------------------------------------------------------

    /**
     * CreateObject of a type; the device picks the instance. Initial values without a priority are sent without one.
     * A refused initial value fails the stage with a {@link com.monindo.protocol.bacnet.BACnetErrorException} whose
     * {@code firstFailedElement()} gives its position.
     *
     * @return the stage of the identifier of the new object (its type must be {@code type})
     */
    CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectType type,
                                                   List<PropertyValue> initialValues);

    /** CreateObject of a given identifier; the ACK must return that identifier. */
    CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectIdentifier object,
                                                   List<PropertyValue> initialValues);

    /** DeleteObject. A device refuses to delete its Device object (object / object-deletion-not-permitted). */
    CompletionStage<Void> deleteObject(DeviceIdentifier device, ObjectIdentifier object);

    // ---- alarms and events --------------------------------------------------------------------------------------

    /**
     * GetEventInformation: one page of event summaries. The client does not page by itself: when
     * {@link EventInformation#moreEvents()} is set, call again with the object of the last summary.
     *
     * @param lastReceived the last object of the previous page, or {@code null} for the first page
     */
    CompletionStage<EventInformation> getEventInformation(DeviceIdentifier device, ObjectIdentifier lastReceived);

    /** GetEventInformation, first page. */
    default CompletionStage<EventInformation> getEventInformation(DeviceIdentifier device) {
        return getEventInformation(device, null);
    }

    /** GetAlarmSummary (deprecated by the standard in favour of GetEventInformation; older devices only have it). */
    CompletionStage<List<AlarmSummary>> getAlarmSummary(DeviceIdentifier device);

    /** GetEnrollmentSummary with the given filters ({@link EnrollmentFilter#all()} for every enrollment). */
    CompletionStage<List<EnrollmentSummary>> getEnrollmentSummary(DeviceIdentifier device, EnrollmentFilter filter);

    /**
     * AcknowledgeAlarm. Issued only when the application calls it.
     *
     * @param processId            acknowledging process identifier, 0..4294967295
     * @param eventObject          the object whose event is acknowledged
     * @param stateAcknowledged    the event state acknowledged
     * @param timeStamp            the time stamp of the notification acknowledged
     * @param source               who acknowledges (operator or process name)
     * @param timeOfAcknowledgment when it was acknowledged
     */
    CompletionStage<Void> acknowledgeAlarm(DeviceIdentifier device, long processId, ObjectIdentifier eventObject,
                                           EventState stateAcknowledged, TimeStamp timeStamp, String source,
                                           TimeStamp timeOfAcknowledgment);

    // ---- device management --------------------------------------------------------------------------------------

    /**
     * DeviceCommunicationControl: asks the device to stop or resume communicating. The stage completes when the
     * device acknowledged; a wrong password fails it with a {@link com.monindo.protocol.bacnet.BACnetErrorException}
     * (security / password-failure).
     *
     * <p>{@link CommunicationState#DISABLED} is deprecated from protocol revision 20: a newer device refuses it. A
     * device disabled without a duration stays silent until an {@link CommunicationState#ENABLED} reaches it.
     *
     * @param duration how long the disabled state lasts, 1..65535 whole minutes, or {@code null} for "until enabled
     *                 again"; must be {@code null} with {@link CommunicationState#ENABLED}
     * @param password the device's password (1..20 characters), or {@code null}. Copied: the array stays the caller's
     *                 to clear; the library overwrites its own copies once the request is encoded or finished. Sent in
     *                 clear text, as the protocol does.
     * @throws IllegalArgumentException for a duration or password out of range
     */
    CompletionStage<Void> deviceCommunicationControl(DeviceIdentifier device, CommunicationState state,
                                                     Duration duration, char[] password);

    /** DeviceCommunicationControl without a duration or a password. */
    default CompletionStage<Void> deviceCommunicationControl(DeviceIdentifier device, CommunicationState state) {
        return deviceCommunicationControl(device, state, null, null);
    }

    /**
     * ReinitializeDevice. The stage completes when the device acknowledged, before it restarts; a wrong password
     * fails it with a {@link com.monindo.protocol.bacnet.BACnetErrorException} (security / password-failure).
     *
     * @param password the device's password (1..20 characters), or {@code null}; handled as in
     *                 {@link #deviceCommunicationControl(DeviceIdentifier, CommunicationState, Duration, char[])}
     * @throws IllegalArgumentException for a password out of range
     */
    CompletionStage<Void> reinitializeDevice(DeviceIdentifier device, ReinitializedState state, char[] password);

    /**
     * TimeSynchronization sent to one device (unconfirmed: the device never answers, and whether it applies the time
     * is its own decision). The stage completes once the datagram was sent, after resolving the device if needed.
     *
     * @param localTime the device's local date and time; year 1900..2154, sent to the hundredth of a second
     * @throws IllegalArgumentException for a year out of range
     */
    CompletionStage<Void> timeSynchronization(DeviceIdentifier device, LocalDateTime localTime);

    /** UTCTimeSynchronization sent to one device; as {@link #timeSynchronization}, with the time in UTC. */
    CompletionStage<Void> utcTimeSynchronization(DeviceIdentifier device, Instant time);

    /** TimeSynchronization broadcast on the local network; completes once sent. */
    CompletionStage<Void> broadcastTimeSynchronization(LocalDateTime localTime);

    /** UTCTimeSynchronization broadcast on the local network; completes once sent. */
    CompletionStage<Void> broadcastUtcTimeSynchronization(Instant time);

    /**
     * Reads the Broadcast Distribution Table of a BBMD. BACnet/IP only.
     *
     * <p>This and the other BBMD calls talk to the BBMD itself, not to a BACnet device: they have no invoke id, so only
     * one call of each kind can be outstanding to one BBMD; a second one fails with
     * {@link com.monindo.protocol.bacnet.BACnetOverloadException}. A refusal fails the stage with
     * {@link com.monindo.protocol.bacnet.BACnetProtocolException}, no answer with
     * {@link com.monindo.protocol.bacnet.BACnetTimeoutException}.
     *
     * @param bbmd the BBMD: a resolved IPv4 address and UDP port
     */
    CompletionStage<List<BroadcastDistributionEntry>> readBroadcastDistributionTable(InetSocketAddress bbmd);

    /**
     * Replaces the Broadcast Distribution Table of a BBMD. Only BBMDs older than protocol revision 17 accept it; the
     * others refuse.
     */
    CompletionStage<Void> writeBroadcastDistributionTable(InetSocketAddress bbmd,
                                                          List<BroadcastDistributionEntry> table);

    /** Reads the Foreign Device Table of a BBMD. */
    CompletionStage<List<ForeignDeviceEntry>> readForeignDeviceTable(InetSocketAddress bbmd);

    /** Deletes one entry of the Foreign Device Table of a BBMD. */
    CompletionStage<Void> deleteForeignDeviceEntry(InetSocketAddress bbmd, InetSocketAddress entry);

    // ---- COV ----------------------------------------------------------------------------------------------------

    /**
     * Cold publisher: each {@link Flow.Subscriber} gets its own BACnet subscription (SubscribeCOV, or
     * SubscribeCOVProperty when {@link CovOptions#property(PropertyReference)} is set), renewed before it expires,
     * re-established after a reconnect, and cancelled when the Flow subscription is cancelled. The first failure to
     * subscribe is signalled with {@code onError}; renewal failures are retried and reported as diagnostic events.
     */
    Flow.Publisher<CovNotification> subscribeCov(DeviceIdentifier device, ObjectIdentifier object,
                                                 CovOptions options);

    /** {@link #subscribeCov(DeviceIdentifier, ObjectIdentifier, CovOptions)} with {@link CovOptions#defaults()}. */
    default Flow.Publisher<CovNotification> subscribeCov(DeviceIdentifier device, ObjectIdentifier object) {
        return subscribeCov(device, object, CovOptions.defaults());
    }

    /**
     * AddListElement: adds elements to a property that holds a list. Elements already present are not an error.
     *
     * @param elements one element, or a {@link BACnetValue.ValueList} of elements
     */
    CompletionStage<Void> addListElement(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                         BACnetValue elements);

    /** RemoveListElement: removes elements from a property that holds a list. */
    CompletionStage<Void> removeListElement(DeviceIdentifier device, ObjectIdentifier object,
                                            PropertyReference property, BACnetValue elements);

    /**
     * Cold publisher as {@link #subscribeCov(DeviceIdentifier, ObjectIdentifier, CovOptions)}, for several properties
     * with one SubscribeCOVPropertyMultiple subscription. A notification about several objects is delivered as one
     * {@link CovNotification} per object. Of the options, the lifetime and the notification type apply.
     */
    Flow.Publisher<CovNotification> subscribeCovMultiple(DeviceIdentifier device,
            List<COVSubscriptionSpecification> specifications, CovOptions options);

    /**
     * Hot publisher of the messages devices send on their own. Without subscriber the client ignores them, and answers
     * the confirmed ones with a Reject.
     */
    Flow.Publisher<ReceivedMessage> receivedMessages();

    /** ConfirmedPrivateTransfer: a vendor's own service. The parameters of the result are its result block. */
    CompletionStage<PrivateTransfer> privateTransfer(DeviceIdentifier device, PrivateTransfer request);

    /** UnconfirmedPrivateTransfer. */
    CompletionStage<Void> sendPrivateTransfer(DeviceIdentifier device, PrivateTransfer request);

    /** ConfirmedTextMessage. */
    CompletionStage<Void> textMessage(DeviceIdentifier device, TextMessage message);

    /** UnconfirmedTextMessage. */
    CompletionStage<Void> sendTextMessage(DeviceIdentifier device, TextMessage message);

    /** LifeSafetyOperation: silence, unsilence or reset. */
    CompletionStage<Void> lifeSafetyOperation(DeviceIdentifier device, LifeSafetyOperationRequest request);

    /** WriteGroup to one device. There is no answer. */
    CompletionStage<Void> writeGroup(DeviceIdentifier device, WriteGroupRequest request);

    /** WriteGroup to every network. */
    CompletionStage<Void> broadcastWriteGroup(WriteGroupRequest request);

    /**
     * WriteGroup to one device that does not read the standard layout. Use another layout than
     * {@link WriteGroupLayout#STANDARD} only for a device that needs it: WriteGroup has no answer, so nothing tells
     * you that a device did not understand it. The client records each such send.
     */
    CompletionStage<Void> writeGroup(DeviceIdentifier device, WriteGroupRequest request, WriteGroupLayout layout);

    /** WriteGroup to every network in the given layout: only devices that read this layout act on it. */
    CompletionStage<Void> broadcastWriteGroup(WriteGroupRequest request, WriteGroupLayout layout);

    /** Who-Am-I: asks a supervisor for a device identity. */
    CompletionStage<Void> broadcastWhoAmI(WhoAmIRequest request);

    /** You-Are: assigns a device identifier or a MAC address to the device with this vendor, model and serial number. */
    CompletionStage<Void> broadcastYouAre(YouAreRequest request);

    /** ConfirmedAuditNotification. */
    CompletionStage<Void> auditNotification(DeviceIdentifier device, AuditNotificationRequest request);

    /** UnconfirmedAuditNotification. */
    CompletionStage<Void> sendAuditNotification(DeviceIdentifier device, AuditNotificationRequest request);

    /** AuditLogQuery. */
    CompletionStage<AuditLogQueryAck> auditLogQuery(DeviceIdentifier device, AuditLogQueryRequest request);

    /** AuthRequest. */
    CompletionStage<AuthResponse> authRequest(DeviceIdentifier device, AuthRequest request);

    /**
     * ReadProperty, with the value as the Java type of its datatype. A value that does not match the datatype fails
     * the stage with a {@link BACnetProtocolException}.
     */
    default <T> CompletionStage<T> readProperty(DeviceIdentifier device, ObjectIdentifier object,
                                                PropertyReference property, Datatype<T> type) {
        Objects.requireNonNull(type, "type");
        return readProperty(device, object, property).thenCompose(value -> {
            try {
                return CompletableFuture.completedFuture(type.decode(value));
            } catch (BACnetProtocolException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    /** WriteProperty of a typed value. */
    default <T> CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object,
                                                    PropertyReference property, Datatype<T> type, T value,
                                                    Priority priority) {
        return writeProperty(device, object, property, type.encode(value), priority);
    }

    /**
     * Builder of a {@link BACnetClient}. The bind address has no default: choose {@link #bindAddress(InetAddress)}
     * (recommended: the address of the interface on the BACnet network) or {@link #bindAllInterfaces()} explicitly.
     */
    final class Builder {
        private InetAddress bindAddress;
        private boolean bindAll;
        private int port = BACnetAddress.DEFAULT_PORT;
        private InetAddress broadcastAddress;
        private String multicastGroup; // IP literal
        private int broadcastPort = -1;
        private Duration apduTimeout = Duration.ofSeconds(3);
        private int retries = 3;
        private Duration segmentTimeout;
        private Duration resolveTimeout = Duration.ofSeconds(3);
        private Duration deviceCacheTtl = Duration.ofHours(1);
        private Priority defaultWritePriority = Priority.LOWEST;
        private ClientLimits limits = ClientLimits.defaults();
        private Executor callbackExecutor;
        private ScheduledExecutorService scheduler;
        private ThreadFactory threadFactory;
        private DiagnosticListener diagnosticListener;
        private boolean acceptNonStandardWriteGroup;
        private SecureConnect secureConnect;
        private DefaultBACnetNode node;
        private int instance = -1;
        private String deviceName;
        private int vendorId = -1;
        private String vendorName = "";
        /** The options set that belong to a node: refused when the node is given. */
        private final Set<String> nodeOptions = new LinkedHashSet<>();

        private Builder() {
        }

        /**
         * Runs the client on {@code node}, shared with a server of the same application: one socket, one Device
         * identity. The socket, identity, timeout, executor, scheduler and thread-factory options then come from the
         * node and must not be set here, and so do the transaction and decoder bounds of {@link ClientLimits}.
         * {@link #close()} leaves the node open.
         */
        public Builder node(BACnetNode node) {
            if (!(Objects.requireNonNull(node, "node") instanceof DefaultBACnetNode n)) {
                throw new IllegalArgumentException("not a node built by BACnetNode.builder()");
            }
            this.node = n;
            return this;
        }

        /**
         * Gives the client a Device identity: instance (0..4194302) and Object_Name, unique on the BACnet
         * internetwork. The client then answers Who-Is, Who-Has and ReadProperty of its Device object, as every BACnet
         * device must. Needs {@link #vendor}. Without it the client serves nothing.
         */
        public Builder device(int instance, String name) {
            if (instance < 0 || instance >= ObjectIdentifier.WILDCARD_INSTANCE) {
                throw new IllegalArgumentException("device instance out of range 0..4194302: " + instance);
            }
            this.deviceName = text(name, "device name");
            if (name.isEmpty()) {
                throw new IllegalArgumentException("device name must not be empty");
            }
            this.instance = instance;
            nodeOptions.add("device");
            return this;
        }

        /** Vendor_Identifier (0..65535, assigned by ASHRAE) and Vendor_Name of the Device object. */
        public Builder vendor(int id, String name) {
            if (id < 0 || id > 0xFFFF) {
                throw new IllegalArgumentException("vendor identifier out of range 0..65535: " + id);
            }
            this.vendorName = text(name, "vendor name");
            this.vendorId = id;
            nodeOptions.add("vendor");
            return this;
        }

        private static String text(String s, String what) {
            Objects.requireNonNull(s, what);
            if (s.length() > DeviceIdentity.MAX_TEXT) {
                throw new IllegalArgumentException(what + " longer than " + DeviceIdentity.MAX_TEXT + " characters");
            }
            return s;
        }

        /**
         * Makes the client a BACnet/SC node (Annex AB): it connects to the hub in {@code settings} over TLS 1.3 and
         * exchanges NPDUs with the other nodes through it. Replaces the BACnet/IP options: do not combine with
         * {@link #bindAddress(InetAddress)} or {@link #bindAllInterfaces()}. {@link #connect()} fails, and the client
         * never listens or connects without credentials, when the certificate, key or CA files are missing, malformed or
         * expired, or when the hub cannot be reached; once connected, a lost hub connection is re-established in the
         * background and requests fail at once while there is none.
         */
        public Builder secureConnect(SecureConnect settings) {
            nodeOptions.add("secureConnect");
            this.secureConnect = Objects.requireNonNull(settings, "settings");
            return this;
        }

        /**
         * Binds the socket to one local address. An IPv4 address makes a BACnet/IP client, whose broadcast address is used
         * unless set explicitly. An IPv6 address of one interface makes a BACnet/IPv6 client, which joins its
         * {@link #multicastGroup(InetAddress)} on that interface.
         */
        public Builder bindAddress(InetAddress address) {
            nodeOptions.add("bindAddress");
            this.bindAddress = Objects.requireNonNull(address, "address");
            this.bindAll = false;
            return this;
        }

        /** Binds the socket to every interface (0.0.0.0). An explicit choice: it widens the attack surface. */
        public Builder bindAllInterfaces() {
            nodeOptions.add("bindAllInterfaces");
            this.bindAddress = null;
            this.bindAll = true;
            return this;
        }

        /**
         * UDP port, default 47808. 0 binds an ephemeral port: unicast requests work, but broadcast
         * I-Ams and COV notifications sent to 47808 are missed.
         */
        public Builder port(int port) {
            nodeOptions.add("port");
            if (port < 0 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 0..65535: " + port);
            }
            this.port = port;
            return this;
        }

        /** Destination of local broadcasts (Who-Is, Who-Has). Default: the bound interface's directed broadcast. */
        public Builder broadcastAddress(InetAddress address) {
            nodeOptions.add("broadcastAddress");
            Objects.requireNonNull(address, "address");
            if (address.getAddress().length != 4) {
                throw new IllegalArgumentException("BACnet/IP (Annex J) needs an IPv4 address");
            }
            this.broadcastAddress = address;
            return this;
        }

        /**
         * The multicast group of a BACnet/IPv6 network. Every node of the network uses the same one. Default:
         * {@code ff02::bac0}, the local link.
         */
        public Builder multicastGroup(InetAddress group) {
            nodeOptions.add("multicastGroup");
            Objects.requireNonNull(group, "group");
            if (group.getAddress().length != 16 || !group.isMulticastAddress()) {
                throw new IllegalArgumentException("the group is an IPv6 multicast address: " + group);
            }
            this.multicastGroup = group.getHostAddress();
            return this;
        }

        /**
         * UDP port broadcasts are sent to. Default: the local port, or 47808 when the local port is ephemeral. Set it
         * when the devices listen on another port than the client (test or lab setups on one host).
         */
        public Builder broadcastPort(int port) {
            nodeOptions.add("broadcastPort");
            if (port < 1 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 1..65535: " + port);
            }
            this.broadcastPort = port;
            return this;
        }

        /** Time to wait for an answer before retrying, 100 ms..60 s; default 3 s. */
        public Builder apduTimeout(Duration timeout) {
            nodeOptions.add("apduTimeout");
            this.apduTimeout = duration(timeout, Duration.ofMillis(100), Duration.ofSeconds(60), "APDU timeout");
            return this;
        }

        /** Retransmissions after a timeout, 0..10; default 3. */
        public Builder retries(int retries) {
            nodeOptions.add("retries");
            if (retries < 0 || retries > 10) {
                throw new IllegalArgumentException("retries out of range 0..10: " + retries);
            }
            this.retries = retries;
            return this;
        }

        /** Time to wait for the next segment of a segmented answer; default the APDU timeout. */
        public Builder segmentTimeout(Duration timeout) {
            nodeOptions.add("segmentTimeout");
            this.segmentTimeout = duration(timeout, Duration.ofMillis(100), Duration.ofSeconds(60), "segment timeout");
            return this;
        }

        /** How long {@link #resolve} waits for an I-Am; default 3 s. */
        public Builder resolveTimeout(Duration timeout) {
            this.resolveTimeout = duration(timeout, Duration.ofMillis(100), Duration.ofSeconds(60), "resolve timeout");
            return this;
        }

        /** How long a discovered binding stays valid without a new I-Am; default 1 h. */
        public Builder deviceCacheTtl(Duration ttl) {
            this.deviceCacheTtl = duration(ttl, Duration.ofSeconds(10), Duration.ofDays(30), "device cache TTL");
            return this;
        }

        /** Priority of writes that do not name one; default 16. */
        public Builder defaultWritePriority(Priority priority) {
            this.defaultWritePriority = Objects.requireNonNull(priority, "priority");
            return this;
        }

        public Builder limits(ClientLimits limits) {
            this.limits = Objects.requireNonNull(limits, "limits");
            return this;
        }

        /**
         * Executor for completions, notifications and diagnostic events (application-owned, never shut down by the
         * client). Default: four library-owned daemon threads with a bounded queue.
         *
         * <p>{@code execute} must return at once and must never run the task on the calling thread (no direct executor,
         * no {@code CallerRunsPolicy}): the caller can be the receive thread. When the executor rejects work, stages
         * complete on one library fallback thread, the Flow items due are dropped and counted, and
         * {@code onSubscribe}, {@code onError} and {@code onComplete} run on the fallback thread. While 1000 callbacks
         * wait there, new operations fail with
         * {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}.
         */
        public Builder callbackExecutor(Executor executor) {
            nodeOptions.add("callbackExecutor");
            this.callbackExecutor = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * Scheduler for timeouts, retries, COV renewal and cache expiry (application-owned, never shut down by the
         * client). Its tasks are short and never block. Default: one library-owned daemon thread.
         */
        public Builder scheduler(ScheduledExecutorService scheduler) {
            nodeOptions.add("scheduler");
            this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
            return this;
        }

        /** Factory of the receive thread and of the library-owned threads. Default: daemon threads named bacnet-*. */
        public Builder threadFactory(ThreadFactory factory) {
            nodeOptions.add("threadFactory");
            this.threadFactory = Objects.requireNonNull(factory, "factory");
            return this;
        }

        /** Receiver of diagnostic events. Default: {@link System.Logger} {@code com.monindo.protocol.bacnet}. */
        public Builder diagnosticListener(DiagnosticListener listener) {
            this.diagnosticListener = Objects.requireNonNull(listener, "listener");
            return this;
        }

        /**
         * Whether {@link BACnetClient#receivedMessages()} also reports WriteGroup requests in the other
         * {@link WriteGroupLayout layouts}. Default {@code false}: such a request is dropped, and a diagnostic event
         * names its layout.
         */
        public Builder acceptNonStandardWriteGroup(boolean accept) {
            this.acceptNonStandardWriteGroup = accept;
            return this;
        }

        /**
         * Builds the client (not connected).
         *
         * @throws IllegalStateException if no bind address was chosen
         */
        public BACnetClient build() {
            if (node != null) {
                if (!nodeOptions.isEmpty()) {
                    throw new IllegalStateException("node(..) provides " + String.join(", ", nodeOptions));
                }
            } else if (secureConnect != null) {
                if (bindAddress != null || bindAll) {
                    throw new IllegalStateException("secureConnect(..) replaces bindAddress(..)/bindAllInterfaces()");
                }
            } else if (bindAddress == null && !bindAll) {
                throw new IllegalStateException("choose bindAddress(..), bindAllInterfaces() or secureConnect(..)");
            }
            boolean ipv6 = bindAddress != null && bindAddress.getAddress().length == 16;
            if (ipv6 && (bindAddress.isAnyLocalAddress() || broadcastAddress != null || broadcastPort > 0)) {
                throw new IllegalStateException(
                        "BACnet/IPv6 needs one bindAddress(..), and has a multicastGroup(..), not a broadcast one");
            }
            if (!ipv6 && multicastGroup != null) {
                throw new IllegalStateException("multicastGroup(..) needs an IPv6 bindAddress(..)");
            }
            DeviceIdentity identity = null;
            if (instance >= 0) {
                if (vendorId < 0) {
                    throw new IllegalStateException("device(..) needs vendor(..)");
                }
                identity = new DeviceIdentity(instance, deviceName, vendorId, vendorName, "bacnet-client", "0.1.0",
                        "0.1.0", null, null);
            }
            ClientConfig config = new ClientConfig(bindAddress, port, ipv6 ? literal(multicastGroup) : broadcastAddress,
                    broadcastPort > 0 ? broadcastPort : (port == 0 ? BACnetAddress.DEFAULT_PORT : port),
                    apduTimeout, retries,
                    segmentTimeout != null ? segmentTimeout : apduTimeout, resolveTimeout, deviceCacheTtl,
                    defaultWritePriority, limits, callbackExecutor, scheduler, threadFactory, diagnosticListener,
                    secureConnect, identity, node, acceptNonStandardWriteGroup);
            return new DefaultBACnetClient(config);
        }

        private static InetAddress literal(String address) {
            if (address == null) {
                return null;
            }
            try {
                return InetAddress.getByName(address); // a literal: no resolution
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);
            }
        }

        private static Duration duration(Duration d, Duration min, Duration max, String what) {
            Objects.requireNonNull(d, what);
            if (d.compareTo(min) < 0 || d.compareTo(max) > 0) {
                throw new IllegalArgumentException(what + " must be between " + min + " and " + max);
            }
            return d;
        }
    }
}
