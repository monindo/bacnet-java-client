package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.support.AnomalyReports;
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
import com.monindo.protocol.bacnet.node.internal.NodeSettings;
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
 * A BACnet client: it finds devices, reads and writes their properties, and receives their notifications.
 *
 * {@snippet class=JavadocSnippetsTest region=quick-start}
 *
 * <h2 id="lifecycle">Lifecycle</h2>
 * Make a client with {@link #builder()}. {@link #connect()} opens the socket. {@link #disconnect()} closes it, and
 * keeps the COV subscriptions: the client makes them again at the next {@code connect()}. {@link #close()} releases
 * all resources; the client cannot be used after it. {@link #getState()} gives the {@linkplain ClientState state}.
 * The client is thread-safe: one client can serve the whole application.
 *
 * <p>The client uses BACnet/IP by default. {@link Builder#bindAddress(InetAddress)} with an IPv6 address makes a
 * BACnet/IPv6 client, and {@link Builder#secureConnect(SecureConnect)} a BACnet/SC client.
 * {@link Builder#node(BACnetNode)} shares the socket and the Device identity with a server of the same application.
 *
 * <h2 id="operations">Operations</h2>
 * Each operation is asynchronous: it returns a {@link CompletionStage} at once. The stage completes one time, in a
 * bounded time: the APDU timeout × (retries + 1), plus four segment timeouts for each next segment of a segmented
 * answer. To wait for the result, use {@link Blocking#await(CompletionStage, Duration)}.
 *
 * <p>Before a request to a device, the client must know its address. It finds the address with a Who-Is, and keeps
 * it in a cache ({@link Builder#deviceCacheTtl(Duration)}). {@link #registerDevice(DeviceIdentifier, BACnetAddress)}
 * gives the address of a device that does not answer a Who-Is, for example on another subnet.
 *
 * <table class="striped">
 *   <caption>Operations of the client</caption>
 *   <thead>
 *     <tr><th scope="col">To do this</th><th scope="col">Use</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">Find devices, objects and routers</th>
 *         <td>{@link #discover(Duration)}, {@link #whoHas(String, Duration)}, {@link #discoverRouters(Duration)},
 *         {@link #discoveredDevices()}</td></tr>
 *     <tr><th scope="row">Read properties</th>
 *         <td>{@link #readProperty(DeviceIdentifier, ObjectIdentifier, PropertyIdentifier)},
 *         {@link #readPropertyMultiple(DeviceIdentifier, List)}, {@link #readBatch(DeviceIdentifier, List)},
 *         {@link #readObjectList(DeviceIdentifier)}, {@link #readRange(DeviceIdentifier, ObjectIdentifier,
 *         PropertyReference, RangeSpec)}</td></tr>
 *     <tr><th scope="row">Write properties</th>
 *         <td>{@link #writeProperty(DeviceIdentifier, ObjectIdentifier, PropertyReference, BACnetValue, Priority)},
 *         {@link #relinquish(DeviceIdentifier, ObjectIdentifier, PropertyIdentifier, Priority)},
 *         {@link #writePropertyMultiple(DeviceIdentifier, List)}</td></tr>
 *     <tr><th scope="row">Follow a value</th>
 *         <td>{@link #monitor(DeviceIdentifier, ObjectIdentifier, PropertyReference, MonitorOptions)},
 *         {@link #subscribeCov(DeviceIdentifier, ObjectIdentifier, CovOptions)}</td></tr>
 *     <tr><th scope="row">Alarms and events</th>
 *         <td>{@link #eventNotifications()}, {@link #getEventInformation(DeviceIdentifier)},
 *         {@link #acknowledgeAlarm(DeviceIdentifier, long, ObjectIdentifier, EventState, TimeStamp, String,
 *         TimeStamp) acknowledgeAlarm}</td></tr>
 *     <tr><th scope="row">Files, objects and lists</th>
 *         <td>{@link #atomicReadFile(DeviceIdentifier, ObjectIdentifier, long, long) atomicReadFile},
 *         {@link #createObject(DeviceIdentifier, ObjectType, List)},
 *         {@link #addListElement(DeviceIdentifier, ObjectIdentifier, PropertyReference, BACnetValue)
 *         addListElement}</td></tr>
 *     <tr><th scope="row">Manage devices</th>
 *         <td>{@link #deviceCommunicationControl(DeviceIdentifier, CommunicationState, Duration, char[])
 *         deviceCommunicationControl}, {@link #reinitializeDevice(DeviceIdentifier, ReinitializedState, char[])
 *         reinitializeDevice}, {@link #timeSynchronization(DeviceIdentifier, LocalDateTime)}</td></tr>
 *     <tr><th scope="row">Manage BBMDs</th>
 *         <td>{@link #readBroadcastDistributionTable(InetSocketAddress)},
 *         {@link #readForeignDeviceTable(InetSocketAddress)}</td></tr>
 *   </tbody>
 * </table>
 *
 * <h2 id="failures">Failures</h2>
 * An argument that is {@code null} or out of range throws an exception at once: {@link NullPointerException} or
 * {@link IllegalArgumentException}. Each other failure fails the stage with a subclass of
 * {@link com.monindo.protocol.bacnet.BACnetException BACnetException}; its description says, for each failure, if
 * the device can have done the request. {@code join()} wraps the failure in a
 * {@link java.util.concurrent.CompletionException}.
 *
 * <p>If you cancel a stage, with {@code toCompletableFuture().cancel(..)}, the client releases the transaction. The
 * request can have reached the device before.
 *
 * <h2 id="threads">Threads</h2>
 * The client uses:
 * <ul>
 *   <li>one receive thread, from the {@linkplain Builder#threadFactory(ThreadFactory) thread factory};</li>
 *   <li>a {@linkplain Builder#scheduler(ScheduledExecutorService) scheduler}, for timeouts, retries, the renewal of
 *       COV subscriptions and the cache;</li>
 *   <li>a {@linkplain Builder#callbackExecutor(Executor) callback executor}, for the stages, the notifications and
 *       the diagnostic events. If the executor refuses a task, the stage completes on a fallback thread of the
 *       library.</li>
 * </ul>
 * The client never shuts down an executor that the application gives. {@link #close()} shuts down the executors
 * that the client makes.
 *
 * @spec https://bacnet.org/ ANSI/ASHRAE Standard 135-2020, BACnet: A Data Communication Protocol for Building
 *       Automation and Control Networks
 */
public interface BACnetClient extends AutoCloseable {

    /**
     * Makes a builder of a client.
     *
     * @return a new builder
     */
    static Builder builder() {
        return new Builder();
    }

    /**
     * Opens the socket, and starts to receive. If the client is connected, the method does nothing. A
     * BACnet/SC client also connects to its hub.
     *
     * @throws BACnetTransportException if the socket cannot be opened, or a BACnet/SC client cannot connect
     *                                  to its hub or read its credentials
     * @throws IllegalStateException    if the client is closed
     */
    void connect() throws BACnetTransportException;

    /**
     * Closes the socket, and fails each pending request with a
     * {@link com.monindo.protocol.bacnet.BACnetClosedException BACnetClosedException}. The client keeps the COV
     * subscriptions, and makes them again at the next {@link #connect()}. If the client is not connected, the
     * method does nothing.
     */
    void disconnect();

    /**
     * Releases all resources: the socket, the threads and the executors that the client made. Pending requests
     * fail, and the publishers complete their subscribers. The client cannot be used after this call. A second
     * call does nothing. The client never shuts down an executor that the application gave.
     */
    @Override
    void close();

    /**
     * Whether the client is connected.
     *
     * @return {@code true} in the state {@link ClientState#CONNECTED}
     */
    boolean isConnected();

    /**
     * The state of the client.
     *
     * @return the state
     */
    ClientState getState();

    /**
     * The statistics of the client, since it was built.
     *
     * @return a copy of the counters at the time of the call
     */
    StatisticsSnapshot statistics();

    // ---- discovery --------------------------------------------------------------------------------------------

    /**
     * Finds the devices: broadcasts a Who-Is, and collects the I-Am answers. The client keeps the address of
     * each device that answers.
     *
     * @param window how long to collect the answers, 10 ms to 10 min
     * @return a stage of the devices that answered, one time each
     */
    CompletionStage<List<DiscoveredDevice>> discover(Duration window);

    /**
     * Finds the devices whose instance is in a range: broadcasts a Who-Is with the range, and collects the
     * answers.
     *
     * @param lowInstance  the lowest instance, 0 to 4194303
     * @param highInstance the highest instance, from {@code lowInstance} to 4194303
     * @param window how long to collect the answers, 10 ms to 10 min
     * @return a stage of the devices that answered, one time each
     * @throws IllegalArgumentException if an instance is out of range, or {@code lowInstance} is more than
     *                                  {@code highInstance}
     */
    CompletionStage<List<DiscoveredDevice>> discover(int lowInstance, int highInstance, Duration window);

    /**
     * Finds the devices of one remote network: sends a Who-Is to that network, and collects the answers. The
     * routers send it only to that network.
     *
     * @param network the network number, 1 to 65534
     * @param window how long to collect the answers, 10 ms to 10 min
     * @return a stage of the devices that answered, one time each
     * @throws IllegalArgumentException if {@code network} is out of range
     */
    CompletionStage<List<DiscoveredDevice>> discoverNetwork(int network, Duration window);

    /**
     * Finds the routers of the local network, and the networks that they reach: broadcasts a
     * Who-Is-Router-To-Network, and collects the answers.
     *
     * @param window how long to collect the answers, 10 ms to 10 min
     * @return a stage of the answers: at most 64 routers, each with at most 1024 networks
     */
    CompletionStage<List<RouterAnnouncement>> discoverRouters(Duration window);

    /**
     * Asks the other devices for the number of the local network: broadcasts a What-Is-Network-Number.
     * {@link BACnetNode#networkNumber()} gives the number that the node knows.
     *
     * @param window how long to collect the answers, 10 ms to 10 min
     * @return a stage of the network number, or empty if no device answers in time
     */
    CompletionStage<Optional<NetworkNumber>> discoverNetworkNumber(Duration window);

    /**
     * Finds the devices that have an object: broadcasts a Who-Has with the identifier, and collects the I-Have
     * answers.
     *
     * @param object the identifier of the object
     * @param window how long to collect the answers, 10 ms to 10 min
     * @return a stage of the answers
     */
    CompletionStage<List<ObjectLocation>> whoHas(ObjectIdentifier object, Duration window);

    /**
     * Finds the devices that have an object with this name: broadcasts a Who-Has with the name, and collects
     * the I-Have answers.
     *
     * @param objectName the Object_Name
     * @param window how long to collect the answers, 10 ms to 10 min
     * @return a stage of the answers
     * @throws IllegalArgumentException if the name is too long for one request
     */
    CompletionStage<List<ObjectLocation>> whoHas(String objectName, Duration window);

    /**
     * The devices that announce themselves: each I-Am that the client accepts, as an answer or not. The
     * publisher is hot: a subscriber gets the I-Am messages that arrive after it subscribes. Each subscriber
     * has a bounded buffer ({@link ClientLimits#notificationBufferSize()}, {@link ClientLimits#overflowPolicy()}).
     *
     * @return the publisher
     */
    Flow.Publisher<DiscoveredDevice> discoveredDevices();

    /**
     * The event notifications that devices send to this client, confirmed and unconfirmed. You configure in the
     * devices which notifications they send to the client: in the Recipient_List of a Notification Class
     * object. The publisher is hot. Each subscriber has a bounded buffer
     * ({@link ClientLimits#notificationBufferSize()}, {@link ClientLimits#overflowPolicy()}), and
     * {@link ClientLimits#maxEventNotificationsPerSecond()} limits the intake.
     *
     * <p>The client accepts event notifications only while the publisher has a subscriber. It acknowledges a
     * confirmed notification after it gave it to the subscribers. When no subscriber listens, it rejects a
     * confirmed notification (unrecognized service), so the device knows that nobody received it, and it
     * ignores an unconfirmed one.
     *
     * @return the publisher
     */
    Flow.Publisher<EventNotification> eventNotifications();

    /**
     * The address of a device in the cache of the client. The method sends nothing.
     *
     * @param device the device
     * @return the device and its address, or empty if the client does not know it
     */
    Optional<DiscoveredDevice> knownDevice(DeviceIdentifier device);

    /**
     * Gives the address of a device, without a Who-Is: for a device on another subnet, or a device of a fixed
     * configuration. A registered address does not expire, and an I-Am does not replace it. An I-Am that
     * gives another address causes a diagnostic event.
     *
     * @param device        the device
     * @param address       its address
     * @param maxApduLength the largest APDU that the device accepts: 50, 128, 206, 480, 1024 or 1476 octets
     * @throws IllegalArgumentException if {@code maxApduLength} is not one of these values
     * @throws IllegalStateException    if the cache is full of registered devices
     */
    void registerDevice(DeviceIdentifier device, BACnetAddress address, int maxApduLength);

    /**
     * Gives the address of a device that accepts APDUs of 1476 octets. The same as
     * {@link #registerDevice(DeviceIdentifier, BACnetAddress, int)} with 1476.
     *
     * @param device  the device
     * @param address its address
     * @throws IllegalStateException if the cache is full of registered devices
     */
    default void registerDevice(DeviceIdentifier device, BACnetAddress address) {
        registerDevice(device, address, 1476);
    }

    /**
     * Removes the address of a device from the cache: a registered address or a found one.
     *
     * @param device the device
     */
    void forgetDevice(DeviceIdentifier device);

    /**
     * Finds the address of a device: from the cache, or with a Who-Is for its instance
     * ({@link Builder#resolveTimeout(Duration)}).
     *
     * @param device the device
     * @return a stage of the device and its address; it fails with
     *         {@link com.monindo.protocol.bacnet.BACnetDeviceNotFoundException BACnetDeviceNotFoundException} if
     *         the device does not answer
     */
    CompletionStage<DiscoveredDevice> resolve(DeviceIdentifier device);

    // ---- property services ------------------------------------------------------------------------------------

    /**
     * Reads one property (ReadProperty).
     *
     * {@snippet class=JavadocSnippetsTest region=read-property}
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @return a stage of the value. A property with one value gives that value. A whole array or list gives a
     *         {@link BACnetValue.ValueList}.
     */
    CompletionStage<BACnetValue> readProperty(DeviceIdentifier device, ObjectIdentifier object,
                                              PropertyReference property);

    /**
     * Reads a whole property (ReadProperty).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property
     * @return a stage of the value, as {@link #readProperty(DeviceIdentifier, ObjectIdentifier,
     *         PropertyReference)} gives it
     */
    default CompletionStage<BACnetValue> readProperty(DeviceIdentifier device, ObjectIdentifier object,
                                                      PropertyIdentifier property) {
        return readProperty(device, object, PropertyReference.of(property));
    }

    /**
     * Reads properties of one or more objects in one request (ReadPropertyMultiple). The device must support
     * this service; {@link #readBatch(DeviceIdentifier, List)} works with each device.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param specifications the objects, and the properties of each one
     * @return a stage of the results, in the order of the request: one for each property, with a value or the
     *         error of the device. ALL, REQUIRED and OPTIONAL give one result for each property that the device
     *         returns.
     */
    CompletionStage<List<PropertyResult>> readPropertyMultiple(DeviceIdentifier device,
                                                               List<ReadAccessSpecification> specifications);

    /**
     * Reads the objects of a device: its whole Object_List, in order, without duplicates. If the device cannot
     * send the list in one answer, the client reads it one element at a time. The client does not see a
     * change of the list during such a read; an element that no longer exists fails the operation.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @return a stage of the object identifiers. It fails with
     *         {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException} if the list is
     *         longer than {@link ClientLimits#maxObjectListSize()}, or too many such operations run.
     */
    CompletionStage<List<ObjectIdentifier>> readObjectList(DeviceIdentifier device);

    /**
     * Reads many properties, from any device. The client splits them into ReadPropertyMultiple requests, or
     * into ReadProperty requests if the device does not support ReadPropertyMultiple.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param specifications the objects, and the properties of each one
     * @return a stage of the results, in the order of the request: one for each property, with a value or the
     *         error of the device. Each other failure fails the whole operation: there is no partial result.
     *         The stage fails with {@link com.monindo.protocol.bacnet.BACnetOverloadException
     *         BACnetOverloadException} for more than {@link ClientLimits#maxBatchReferences()} properties, or if
     *         too many such operations run.
     * @throws IllegalArgumentException if the list is empty, or names the property ALL, REQUIRED or OPTIONAL
     */
    CompletionStage<List<PropertyResult>> readBatch(DeviceIdentifier device,
                                                    List<ReadAccessSpecification> specifications);

    /**
     * Follows the value of one property. The publisher is cold: each {@link Flow.Subscriber} gets its own COV
     * subscription. If the device refuses the subscription, the client reads the value at intervals instead.
     *
     * {@snippet class=JavadocSnippetsTest region=monitor}
     *
     * <p>The publisher sends an update when the value changes, or when the kind of failure changes. With COV,
     * the client also reads the value one time for each lifetime of the subscription. If the client is closed,
     * or the device is not known, when you subscribe, the subscriber gets {@code onError}; later failures are
     * updates. {@link #close()} completes the subscribers.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param options  how to follow the value: COV or reads, and their intervals
     * @return the publisher
     * @throws IllegalArgumentException for the property ALL, REQUIRED or OPTIONAL, or if the COV options name
     *                                  another property
     */
    Flow.Publisher<ValueUpdate> monitor(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                        MonitorOptions options);

    /**
     * Writes one property at a priority (WriteProperty). The priority applies to a commandable property, such
     * as the Present_Value of an output; the device ignores it for other properties.
     *
     * {@snippet class=JavadocSnippetsTest region=write-property}
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param value    the value
     * @param priority the priority of the command
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                        BACnetValue value, Priority priority);

    /**
     * Writes one property without a priority (WriteProperty). The device then writes a commandable property at
     * priority 16, the lowest. Some devices refuse a priority for a property that is not commandable, so use this method
     * for such a property. If the client has a {@linkplain Builder#defaultWritePriority(Priority) default priority}, the
     * request holds that one.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param value    the value
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                        BACnetValue value);

    /**
     * Releases a command: writes NULL at a priority. The device then uses the value of the next priority that
     * has one, or the Relinquish_Default. The priority is always explicit.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the commandable property, such as Present_Value
     * @param priority the priority of the command to release
     * @return a stage that completes when the device acknowledged the request
     */
    default CompletionStage<Void> relinquish(DeviceIdentifier device, ObjectIdentifier object,
                                             PropertyIdentifier property, Priority priority) {
        Objects.requireNonNull(priority, "priority");
        return writeProperty(device, object, PropertyReference.of(property), BACnetValue.Null.INSTANCE, priority);
    }

    /**
     * Writes properties of one or more objects in one request (WritePropertyMultiple). A value without a
     * priority is sent without one, as in {@link #writeProperty(DeviceIdentifier, ObjectIdentifier, PropertyReference,
     * BACnetValue)}, unless the client has a {@linkplain Builder#defaultWritePriority(Priority) default priority}.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param specifications the objects, and the values of each one
     * @return a stage that completes when the device wrote all values. If a write fails, the stage fails with
     *         a {@link com.monindo.protocol.bacnet.BACnetErrorException BACnetErrorException} that names the
     *         first failed write; the writes before it stay done.
     */
    CompletionStage<Void> writePropertyMultiple(DeviceIdentifier device, List<WriteAccessSpecification> specifications);

    /**
     * Reads a part of a list property (ReadRange): for example, the log buffer of a Trend Log object. The
     * answer must name the object and the property of the request.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param range    {@link RangeSpec#all()} for the whole list, or a range by position, by sequence number or
     *                 by time
     * @return a stage of the items, as decoded elements: see {@link ReadRangeResult}
     */
    CompletionStage<ReadRangeResult> readRange(DeviceIdentifier device, ObjectIdentifier object,
                                               PropertyReference property, RangeSpec range);

    // ---- file access --------------------------------------------------------------------------------------------

    /**
     * Reads octets of a file (AtomicReadFile, stream access).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param file          a File object
     * @param startPosition the first octet, 0 or more
     * @param count         the number of octets to read, 0 to 4294967295
     * @return a stage of the octets. The device can return fewer octets;
     *         {@link FileStreamResult#endOfFile()} tells if they reach the end of the file.
     * @throws IllegalArgumentException if {@code file} is not a File object, or a number is out of range
     */
    CompletionStage<FileStreamResult> atomicReadFile(DeviceIdentifier device, ObjectIdentifier file,
                                                     long startPosition, long count);

    /**
     * Reads records of a file (AtomicReadFile, record access).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param file        a File object
     * @param startRecord the first record, 0 or more
     * @param count       the number of records to read, 0 to 4294967295
     * @return a stage of the records. The device can return fewer records;
     *         {@link FileRecordResult#endOfFile()} tells if they reach the end of the file.
     * @throws IllegalArgumentException if {@code file} is not a File object, or a number is out of range
     */
    CompletionStage<FileRecordResult> atomicReadFileRecords(DeviceIdentifier device, ObjectIdentifier file,
                                                            long startRecord, long count);

    /**
     * Writes octets to a file (AtomicWriteFile, stream access). If the data is larger than one APDU of the
     * device, the client sends it in segments when the device accepts them
     * ({@link ClientLimits#maxSegmentsAccepted()}); else the data must fit in one APDU.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param file          a File object
     * @param startPosition the first octet to write, or -1 to append to the file
     * @param data          the octets; the client copies them
     * @return a stage of the position where the device wrote the data
     * @throws IllegalArgumentException if {@code file} is not a File object, or a number is out of range
     */
    CompletionStage<Long> atomicWriteFile(DeviceIdentifier device, ObjectIdentifier file, long startPosition,
                                          byte[] data);

    /**
     * Writes records to a file (AtomicWriteFile, record access). The records must fit in one APDU of the
     * device, or in segments as for {@link #atomicWriteFile(DeviceIdentifier, ObjectIdentifier, long, byte[])
     * atomicWriteFile}.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param file        a File object
     * @param startRecord the first record to write, or -1 to append to the file
     * @param records     the records; the client copies them
     * @return a stage of the number of the record where the device wrote the first record
     * @throws IllegalArgumentException if {@code file} is not a File object, or a number is out of range
     */
    CompletionStage<Long> atomicWriteFileRecords(DeviceIdentifier device, ObjectIdentifier file, long startRecord,
                                                 List<byte[]> records);

    // ---- object management --------------------------------------------------------------------------------------

    /**
     * Makes a new object of a type (CreateObject); the device chooses the instance. The client sends an initial
     * value without a priority without one.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param type          the object type
     * @param initialValues the values of properties of the new object; can be empty
     * @return a stage of the identifier of the new object, of the type {@code type}. If the device refuses an
     *         initial value, the stage fails with a {@link com.monindo.protocol.bacnet.BACnetErrorException
     *         BACnetErrorException} whose {@code firstFailedElement()} gives its position.
     */
    CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectType type,
                                                   List<PropertyValue> initialValues);

    /**
     * Makes a new object with an identifier (CreateObject). The answer must give the same identifier.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object        the identifier of the new object
     * @param initialValues the values of properties of the new object; can be empty
     * @return a stage of the identifier of the new object
     */
    CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectIdentifier object,
                                                   List<PropertyValue> initialValues);

    /**
     * Deletes an object (DeleteObject). A device refuses to delete its Device object
     * (object, object-deletion-not-permitted).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object to delete
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> deleteObject(DeviceIdentifier device, ObjectIdentifier object);

    // ---- alarms and events --------------------------------------------------------------------------------------

    /**
     * Reads one page of the event states of a device (GetEventInformation). The client does not read the next
     * pages itself: when {@link EventInformation#moreEvents()} is {@code true}, call again with the object of
     * the last summary.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param lastReceived the object of the last summary of the previous page, or {@code null} for the first
     *                     page
     * @return a stage of the page
     */
    CompletionStage<EventInformation> getEventInformation(DeviceIdentifier device, ObjectIdentifier lastReceived);

    /**
     * Reads the first page of the event states of a device (GetEventInformation).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @return a stage of the page
     */
    default CompletionStage<EventInformation> getEventInformation(DeviceIdentifier device) {
        return getEventInformation(device, null);
    }

    /**
     * Reads the active alarms of a device (GetAlarmSummary). The standard replaces this service with
     * GetEventInformation; only older devices need it.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @return a stage of the alarms
     */
    CompletionStage<List<AlarmSummary>> getAlarmSummary(DeviceIdentifier device);

    /**
     * Reads the event enrollments of a device that pass a filter (GetEnrollmentSummary).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param filter the filter; {@link EnrollmentFilter#all()} for all enrollments
     * @return a stage of the enrollments
     */
    CompletionStage<List<EnrollmentSummary>> getEnrollmentSummary(DeviceIdentifier device, EnrollmentFilter filter);

    /**
     * Acknowledges an alarm (AcknowledgeAlarm). The client sends it only when the application calls this
     * method.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param processId            the identifier of the process that acknowledges, 0 to 4294967295
     * @param eventObject          the object whose event you acknowledge
     * @param stateAcknowledged    the event state that you acknowledge
     * @param timeStamp            the time stamp of the notification that you acknowledge
     * @param source               who acknowledges: the name of an operator or of a process
     * @param timeOfAcknowledgment when the acknowledgement occurred
     * @return a stage that completes when the device acknowledged the request
     * @throws IllegalArgumentException if {@code processId} is out of range
     */
    CompletionStage<Void> acknowledgeAlarm(DeviceIdentifier device, long processId, ObjectIdentifier eventObject,
                                           EventState stateAcknowledged, TimeStamp timeStamp, String source,
                                           TimeStamp timeOfAcknowledgment);

    // ---- device management --------------------------------------------------------------------------------------

    /**
     * Asks a device to stop or to start again to communicate (DeviceCommunicationControl). A wrong password
     * fails the stage with a {@link com.monindo.protocol.bacnet.BACnetErrorException BACnetErrorException}
     * (security, password-failure).
     *
     * <p>{@link CommunicationState#DISABLED} is deprecated from protocol revision 20: a newer device refuses
     * it. A device that is disabled without a duration stays silent until an {@link CommunicationState#ENABLED}
     * reaches it.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param state    the new state
     * @param duration how long the state lasts, 1 to 65535 whole minutes, or {@code null} for no limit; must be
     *                 {@code null} with {@link CommunicationState#ENABLED}
     * @param password the password of the device, 1 to 20 characters, or {@code null}. The client copies it:
     *                 the array stays yours to clear. The library overwrites its own copies when it no longer
     *                 needs them. The protocol sends the password as clear text.
     * @return a stage that completes when the device acknowledged the request
     * @throws IllegalArgumentException if the duration or the password is out of range
     */
    CompletionStage<Void> deviceCommunicationControl(DeviceIdentifier device, CommunicationState state,
                                                     Duration duration, char[] password);

    /**
     * Asks a device to stop or to start again to communicate, without a duration or a password
     * (DeviceCommunicationControl).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param state  the new state
     * @return a stage that completes when the device acknowledged the request
     */
    default CompletionStage<Void> deviceCommunicationControl(DeviceIdentifier device, CommunicationState state) {
        return deviceCommunicationControl(device, state, null, null);
    }

    /**
     * Asks a device to restart, or to back up or restore its configuration (ReinitializeDevice). A wrong
     * password fails the stage with a {@link com.monindo.protocol.bacnet.BACnetErrorException
     * BACnetErrorException} (security, password-failure).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param state    what the device must do
     * @param password the password of the device, 1 to 20 characters, or {@code null}; the client handles it as
     *                 {@link #deviceCommunicationControl(DeviceIdentifier, CommunicationState, Duration,
     *                 char[]) deviceCommunicationControl} does
     * @return a stage that completes when the device acknowledged the request, before it restarts
     * @throws IllegalArgumentException if the password is out of range
     */
    CompletionStage<Void> reinitializeDevice(DeviceIdentifier device, ReinitializedState state, char[] password);

    /**
     * Sends the local date and time to one device (TimeSynchronization). The request is unconfirmed: the device
     * does not answer, and decides itself if it uses the time.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param localTime the local date and time of the device; year 1900 to 2154. The client sends it to the
     *                  hundredth of a second.
     * @return a stage that completes when the client sent the request, after it found the device
     * @throws IllegalArgumentException if the year is out of range
     */
    CompletionStage<Void> timeSynchronization(DeviceIdentifier device, LocalDateTime localTime);

    /**
     * Sends the UTC date and time to one device (UTCTimeSynchronization). The request is unconfirmed, as
     * {@link #timeSynchronization(DeviceIdentifier, LocalDateTime)} is.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param time the time; year 1900 to 2154 in UTC
     * @return a stage that completes when the client sent the request, after it found the device
     * @throws IllegalArgumentException if the year is out of range
     */
    CompletionStage<Void> utcTimeSynchronization(DeviceIdentifier device, Instant time);

    /**
     * Broadcasts the local date and time on the local network (TimeSynchronization).
     *
     * @param localTime the local date and time; year 1900 to 2154
     * @return a stage that completes when the client sent the request
     * @throws IllegalArgumentException if the year is out of range
     */
    CompletionStage<Void> broadcastTimeSynchronization(LocalDateTime localTime);

    /**
     * Broadcasts the UTC date and time on the local network (UTCTimeSynchronization).
     *
     * @param time the time; year 1900 to 2154 in UTC
     * @return a stage that completes when the client sent the request
     * @throws IllegalArgumentException if the year is out of range
     */
    CompletionStage<Void> broadcastUtcTimeSynchronization(Instant time);

    /**
     * Reads the Broadcast Distribution Table of a BBMD. BACnet/IP only.
     *
     * <p>This method and the other BBMD methods talk to the BBMD, not to a BACnet device. Their messages have no
     * invoke ID: only one call of each kind can wait for an answer from one BBMD, and a second one fails with
     * {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}. A refusal fails the
     * stage with {@link com.monindo.protocol.bacnet.BACnetProtocolException BACnetProtocolException}, and no
     * answer with {@link com.monindo.protocol.bacnet.BACnetTimeoutException BACnetTimeoutException}.
     *
     * @param bbmd the IPv4 address and the UDP port of the BBMD
     * @return a stage of the entries of the table
     */
    CompletionStage<List<BroadcastDistributionEntry>> readBroadcastDistributionTable(InetSocketAddress bbmd);

    /**
     * Replaces the Broadcast Distribution Table of a BBMD. Only a BBMD older than protocol revision 17 accepts
     * it; the others refuse it. Read {@link #readBroadcastDistributionTable(InetSocketAddress)} for the rules of
     * the BBMD methods.
     *
     * @param bbmd  the IPv4 address and the UDP port of the BBMD
     * @param table the new entries of the table
     * @return a stage that completes when the BBMD accepted the table
     */
    CompletionStage<Void> writeBroadcastDistributionTable(InetSocketAddress bbmd,
                                                          List<BroadcastDistributionEntry> table);

    /**
     * Reads the Foreign Device Table of a BBMD: the foreign devices that registered with it. Read
     * {@link #readBroadcastDistributionTable(InetSocketAddress)} for the rules of the BBMD methods.
     *
     * @param bbmd the IPv4 address and the UDP port of the BBMD
     * @return a stage of the entries of the table
     */
    CompletionStage<List<ForeignDeviceEntry>> readForeignDeviceTable(InetSocketAddress bbmd);

    /**
     * Deletes one entry of the Foreign Device Table of a BBMD. Read
     * {@link #readBroadcastDistributionTable(InetSocketAddress)} for the rules of the BBMD methods.
     *
     * @param bbmd  the IPv4 address and the UDP port of the BBMD
     * @param entry the address of the foreign device to delete
     * @return a stage that completes when the BBMD deleted the entry
     */
    CompletionStage<Void> deleteForeignDeviceEntry(InetSocketAddress bbmd, InetSocketAddress entry);

    // ---- COV ----------------------------------------------------------------------------------------------------

    /**
     * Receives the changes of value of an object. The publisher is cold: each {@link Flow.Subscriber} gets its
     * own BACnet subscription: SubscribeCOV, or SubscribeCOVProperty if
     * {@link CovOptions#property(PropertyReference)} is set.
     *
     * <p>The client renews the subscription before it expires, makes it again after a reconnection, and
     * cancels it when the subscriber cancels. If the first subscription fails, the subscriber gets
     * {@code onError}. The client tries a failed renewal again, and reports it as a diagnostic event.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param options  the options of the subscription
     * @return the publisher
     */
    Flow.Publisher<CovNotification> subscribeCov(DeviceIdentifier device, ObjectIdentifier object,
                                                 CovOptions options);

    /**
     * Receives the changes of value of an object, with the default options. The same as
     * {@link #subscribeCov(DeviceIdentifier, ObjectIdentifier, CovOptions)} with {@link CovOptions#defaults()}.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @return the publisher
     */
    default Flow.Publisher<CovNotification> subscribeCov(DeviceIdentifier device, ObjectIdentifier object) {
        return subscribeCov(device, object, CovOptions.defaults());
    }

    /**
     * Adds elements to a property that holds a list (AddListElement). An element that is already in the list
     * is not an error.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param elements one element, or a {@link BACnetValue.ValueList} of elements
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> addListElement(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                         BACnetValue elements);

    /**
     * Removes elements from a property that holds a list (RemoveListElement).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param elements one element, or a {@link BACnetValue.ValueList} of elements
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> removeListElement(DeviceIdentifier device, ObjectIdentifier object,
                                            PropertyReference property, BACnetValue elements);

    /**
     * Receives the changes of value of several properties, with one SubscribeCOVPropertyMultiple subscription.
     * The publisher works as {@link #subscribeCov(DeviceIdentifier, ObjectIdentifier, CovOptions) subscribeCov}
     * does. A notification about several objects gives one {@link CovNotification} for each object.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param specifications the objects, and the properties of each one
     * @param options        the options; only the lifetime and the notification type apply
     * @return the publisher
     * @throws IllegalArgumentException if the list is empty
     */
    Flow.Publisher<CovNotification> subscribeCovMultiple(DeviceIdentifier device,
            List<COVSubscriptionSpecification> specifications, CovOptions options);

    /**
     * The other messages that devices send on their own: private transfers, text messages, WriteGroup, Who-Am-I
     * and You-Are, audit notifications. The publisher is hot. Without a subscriber, the client ignores these
     * messages, and answers a confirmed one with a Reject.
     *
     * @return the publisher
     */
    Flow.Publisher<ReceivedMessage> receivedMessages();

    /**
     * Calls a service of a vendor (ConfirmedPrivateTransfer).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the vendor, the service number and the parameters
     * @return a stage of the answer: its parameters are the result block of the device
     */
    CompletionStage<PrivateTransfer> privateTransfer(DeviceIdentifier device, PrivateTransfer request);

    /**
     * Sends a service of a vendor, without an answer (UnconfirmedPrivateTransfer).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the vendor, the service number and the parameters
     * @return a stage that completes when the client sent the request, after it found the device
     */
    CompletionStage<Void> sendPrivateTransfer(DeviceIdentifier device, PrivateTransfer request);

    /**
     * Sends a text message, which the device acknowledges (ConfirmedTextMessage).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param message the message
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> textMessage(DeviceIdentifier device, TextMessage message);

    /**
     * Sends a text message, without an answer (UnconfirmedTextMessage).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param message the message
     * @return a stage that completes when the client sent the request, after it found the device
     */
    CompletionStage<Void> sendTextMessage(DeviceIdentifier device, TextMessage message);

    /**
     * Asks a device to silence, unsilence or reset a life safety object (LifeSafetyOperation).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the operation and its target
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> lifeSafetyOperation(DeviceIdentifier device, LifeSafetyOperationRequest request);

    /**
     * Writes values to the channels of a control group of one device (WriteGroup). The request is
     * unconfirmed: the device does not answer.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the group, the priority and the values
     * @return a stage that completes when the client sent the request, after it found the device
     */
    CompletionStage<Void> writeGroup(DeviceIdentifier device, WriteGroupRequest request);

    /**
     * Writes values to the channels of a control group, on all networks (WriteGroup).
     *
     * @param request the group, the priority and the values
     * @return a stage that completes when the client sent the request
     */
    CompletionStage<Void> broadcastWriteGroup(WriteGroupRequest request);

    /**
     * Writes values to a control group of one device that does not read the standard layout (WriteGroup). Use
     * a layout other than {@link WriteGroupLayout#STANDARD} only for a device that needs it: WriteGroup has no
     * answer, so nothing tells you that a device did not understand the request. The client records each
     * such request as a diagnostic event.
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the group, the priority and the values
     * @param layout  the layout of the request
     * @return a stage that completes when the client sent the request, after it found the device
     */
    CompletionStage<Void> writeGroup(DeviceIdentifier device, WriteGroupRequest request, WriteGroupLayout layout);

    /**
     * Writes values to a control group, on all networks, in a layout (WriteGroup). Only the devices that read
     * this layout use the request.
     *
     * @param request the group, the priority and the values
     * @param layout  the layout of the request
     * @return a stage that completes when the client sent the request
     */
    CompletionStage<Void> broadcastWriteGroup(WriteGroupRequest request, WriteGroupLayout layout);

    /**
     * Asks a supervisor for a device identity (Who-Am-I).
     *
     * @param request the vendor, the model and the serial number of the device
     * @return a stage that completes when the client sent the request
     */
    CompletionStage<Void> broadcastWhoAmI(WhoAmIRequest request);

    /**
     * Gives a device identifier or a MAC address to the device with a vendor, a model and a serial number
     * (You-Are).
     *
     * @param request the device, and what it gets
     * @return a stage that completes when the client sent the request
     */
    CompletionStage<Void> broadcastYouAre(YouAreRequest request);

    /**
     * Sends audit notifications, which the device acknowledges (ConfirmedAuditNotification).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the notifications
     * @return a stage that completes when the device acknowledged the request
     */
    CompletionStage<Void> auditNotification(DeviceIdentifier device, AuditNotificationRequest request);

    /**
     * Sends audit notifications, without an answer (UnconfirmedAuditNotification).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the notifications
     * @return a stage that completes when the client sent the request, after it found the device
     */
    CompletionStage<Void> sendAuditNotification(DeviceIdentifier device, AuditNotificationRequest request);

    /**
     * Reads records of an audit log (AuditLogQuery).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the audit log, the query and the number of records
     * @return a stage of the records
     */
    CompletionStage<AuditLogQueryAck> auditLogQuery(DeviceIdentifier device, AuditLogQueryRequest request);

    /**
     * Sends an authentication request (AuthRequest).
     *
     * @param device the device; the client finds its address first, if it does not know it
     * @param request the request
     * @return a stage of the answer of the device
     */
    CompletionStage<AuthResponse> authRequest(DeviceIdentifier device, AuthRequest request);

    /**
     * Reads one property (ReadProperty), and converts the value to the Java type of its datatype.
     *
     * {@snippet class=JavadocSnippetsTest region=read-typed}
     *
     * @param <T>      the Java type of the value
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param type     the datatype of the property, such as {@code DateTime.TYPE}
     * @return a stage of the value. A value that does not match the datatype fails the stage with a
     *         {@link BACnetProtocolException}.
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

    /**
     * Writes one property at a priority (WriteProperty), from a value of a Java type.
     *
     * @param <T>      the Java type of the value
     * @param device the device; the client finds its address first, if it does not know it
     * @param object the object
     * @param property the property, and as an option one array index
     * @param type     the datatype of the property
     * @param value    the value
     * @param priority the priority of the command
     * @return a stage that completes when the device acknowledged the request
     */
    default <T> CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object,
                                                    PropertyReference property, Datatype<T> type, T value,
                                                    Priority priority) {
        return writeProperty(device, object, property, type.encode(value), priority);
    }

    /**
     * The builder of a {@link BACnetClient}. Choose where the client listens, with exactly one of
     * {@link #bindAddress(InetAddress)}, {@link #bindAllInterfaces()}, {@link #secureConnect(SecureConnect)} or
     * {@link #node(BACnetNode)}: there is no default. The address of the interface on the BACnet network is the
     * best choice. The other options have defaults.
     *
     * <p>A builder is not thread-safe. Each method checks its argument, and throws {@link NullPointerException} or
     * {@link IllegalArgumentException} for a bad one.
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
        private Priority defaultWritePriority; // null: a write without a priority is sent without one
        private ClientLimits limits = ClientLimits.defaults();
        private Executor callbackExecutor;
        private ScheduledExecutorService scheduler;
        private ThreadFactory threadFactory;
        private DiagnosticListener diagnosticListener;
        private boolean anomalyReports;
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
         * Runs the client on a node that it shares with a server of the same application: one socket, one Device
         * identity. The node then gives the socket, the identity, the timeouts, the executors and the thread factory:
         * do not set them here. The same applies to the transaction and decoder limits of {@link ClientLimits}.
         * {@link BACnetClient#close()} does not close the node.
         *
         * @param node a node that {@link BACnetNode#builder()} made
         * @return this builder
         * @throws IllegalArgumentException if the node was not made by {@link BACnetNode#builder()}
         */
        public Builder node(BACnetNode node) {
            if (!(Objects.requireNonNull(node, "node") instanceof DefaultBACnetNode n)) {
                throw new IllegalArgumentException("not a node built by BACnetNode.builder()");
            }
            this.node = n;
            return this;
        }

        /**
         * Gives the client a Device identity. The client then answers Who-Is, Who-Has and ReadProperty of its Device
         * object, as each BACnet device must. It needs {@link #vendor(int, String)}. Without a Device identity, the
         * client answers none of these requests. The Firmware_Revision and the Application_Software_Version of the
         * object are the version of this library.
         *
         * @param instance the instance of the Device object, 0 to 4194302, unique on the BACnet internetwork
         * @param name     the Object_Name of the Device object, not empty, unique on the BACnet internetwork
         * @return this builder
         * @throws IllegalArgumentException if the instance is out of range, or the name is empty or too long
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

        /**
         * The vendor of the Device object of the client.
         *
         * @param id   the Vendor_Identifier, 0 to 65535, that ASHRAE assigned to the vendor
         * @param name the Vendor_Name
         * @return this builder
         * @throws IllegalArgumentException if the identifier is out of range, or the name is too long
         */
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
         * Makes the client a BACnet/SC node: it connects to the hub of the settings over TLS 1.3, and exchanges
         * messages with the other nodes through the hub. Do not use it with {@link #bindAddress(InetAddress)} or
         * {@link #bindAllInterfaces()}.
         *
         * <p>{@link BACnetClient#connect()} fails if the certificate, the key or the CA files are missing, not valid or
         * expired, or if the hub cannot be reached: the client never connects without credentials. After it connects,
         * the
         * client connects again in the background when it loses the hub. While it has no hub, requests fail at once.
         *
         * @param settings the hub, the credentials and the timers
         * @return this builder
         */
        public Builder secureConnect(SecureConnect settings) {
            nodeOptions.add("secureConnect");
            this.secureConnect = Objects.requireNonNull(settings, "settings");
            return this;
        }

        /**
         * Opens the socket on one local address. An IPv4 address makes a BACnet/IP client, which broadcasts to the
         * directed broadcast address of the interface, unless {@link #broadcastAddress(InetAddress)} is set. An IPv6
         * address of one interface makes a BACnet/IPv6 client, which joins its {@link #multicastGroup(InetAddress)} on
         * that interface.
         *
         * @param address the address of the interface on the BACnet network
         * @return this builder
         */
        public Builder bindAddress(InetAddress address) {
            nodeOptions.add("bindAddress");
            this.bindAddress = Objects.requireNonNull(address, "address");
            this.bindAll = false;
            return this;
        }

        /**
         * Opens the socket on all interfaces (0.0.0.0). Choose it explicitly: it makes the client reachable from more
         * networks.
         *
         * @return this builder
         */
        public Builder bindAllInterfaces() {
            nodeOptions.add("bindAllInterfaces");
            this.bindAddress = null;
            this.bindAll = true;
            return this;
        }

        /**
         * The local UDP port; 47808 by default. With 0, the system chooses a free port: requests to one device work,
         * but the client does not receive the I-Am broadcasts and the COV notifications sent to port 47808.
         *
         * @param port the port, 0 to 65535
         * @return this builder
         * @throws IllegalArgumentException if the port is out of range
         */
        public Builder port(int port) {
            nodeOptions.add("port");
            if (port < 0 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 0..65535: " + port);
            }
            this.port = port;
            return this;
        }

        /**
         * Where the client sends its local broadcasts, such as Who-Is and Who-Has. By default, the directed broadcast
         * address of the interface of {@link #bindAddress(InetAddress)}.
         *
         * @param address an IPv4 address
         * @return this builder
         * @throws IllegalArgumentException if the address is not IPv4
         */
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
         * The multicast group of a BACnet/IPv6 network: all nodes of the network use the same one. By default,
         * {@code ff02::bac0}, the group of the local link.
         *
         * @param group an IPv6 multicast address
         * @return this builder
         * @throws IllegalArgumentException if the group is not an IPv6 multicast address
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
         * The UDP port of the broadcasts. By default, the local port, or 47808 if the local port is 0. Set it when the
         * devices listen on a port other than the client, for example in a test on one computer.
         *
         * @param port the port, 1 to 65535
         * @return this builder
         * @throws IllegalArgumentException if the port is out of range
         */
        public Builder broadcastPort(int port) {
            nodeOptions.add("broadcastPort");
            if (port < 1 || port > 0xFFFF) {
                throw new IllegalArgumentException("port out of range 1..65535: " + port);
            }
            this.broadcastPort = port;
            return this;
        }

        /**
         * How long the client waits for an answer before it sends the request again; 3 s by default.
         *
         * @param timeout the time, 100 ms to 60 s
         * @return this builder
         * @throws IllegalArgumentException if the time is out of range
         */
        public Builder apduTimeout(Duration timeout) {
            nodeOptions.add("apduTimeout");
            this.apduTimeout = duration(timeout, Duration.ofMillis(100), Duration.ofSeconds(60), "APDU timeout");
            return this;
        }

        /**
         * How many times the client sends a request again after a timeout; 3 by default.
         *
         * @param retries the number, 0 to 10
         * @return this builder
         * @throws IllegalArgumentException if the number is out of range
         */
        public Builder retries(int retries) {
            nodeOptions.add("retries");
            if (retries < 0 || retries > 10) {
                throw new IllegalArgumentException("retries out of range 0..10: " + retries);
            }
            this.retries = retries;
            return this;
        }

        /**
         * Sets the segment timeout; the APDU timeout by default. The client waits four times this time for the next
         * segment of a segmented answer. It waits one time this time for the Segment-ACK of a segmented request,
         * then sends the window again.
         *
         * @param timeout the time, 100 ms to 60 s
         * @return this builder
         * @throws IllegalArgumentException if the time is out of range
         */
        public Builder segmentTimeout(Duration timeout) {
            nodeOptions.add("segmentTimeout");
            this.segmentTimeout = duration(timeout, Duration.ofMillis(100), Duration.ofSeconds(60), "segment timeout");
            return this;
        }

        /**
         * How long {@link BACnetClient#resolve(DeviceIdentifier)} waits for an I-Am; 3 s by default.
         *
         * @param timeout the time, 100 ms to 60 s
         * @return this builder
         * @throws IllegalArgumentException if the time is out of range
         */
        public Builder resolveTimeout(Duration timeout) {
            this.resolveTimeout = duration(timeout, Duration.ofMillis(100), Duration.ofSeconds(60), "resolve timeout");
            return this;
        }

        /**
         * How long the client keeps the address of a device without a new I-Am; 1 h by default. A registered address
         * does not expire.
         *
         * @param ttl the time, 10 s to 30 days
         * @return this builder
         * @throws IllegalArgumentException if the time is out of range
         */
        public Builder deviceCacheTtl(Duration ttl) {
            this.deviceCacheTtl = duration(ttl, Duration.ofSeconds(10), Duration.ofDays(30), "device cache TTL");
            return this;
        }

        /**
         * The priority that the client sends with a write that does not give one. By default it sends none, and the device
         * writes a commandable property at priority 16, the lowest. With this option, the client sends the priority also
         * for a property that is not commandable, and some devices refuse such a write.
         *
         * @param priority the priority
         * @return this builder
         */
        public Builder defaultWritePriority(Priority priority) {
            this.defaultWritePriority = Objects.requireNonNull(priority, "priority");
            return this;
        }

        /**
         * The limits of the client: buffers, sizes of answers and of operations. {@link ClientLimits#defaults()} by
         * default.
         *
         * {@snippet class=JavadocSnippetsTest region=client-limits}
         *
         * @param limits the limits
         * @return this builder
         */
        public Builder limits(ClientLimits limits) {
            this.limits = Objects.requireNonNull(limits, "limits");
            return this;
        }

        /**
         * The executor of the stages, the notifications and the diagnostic events. The application owns it: the
         * client never shuts it down. By default, four daemon threads of the library, with a bounded queue.
         *
         * <p>{@code execute} must return at once, and must never run the task on the calling thread: no direct
         * executor, no {@code CallerRunsPolicy}. The caller can be the receive thread. When the executor refuses a
         * task, the stages complete on one fallback thread of the library, the client drops and counts the Flow items,
         * and {@code onSubscribe}, {@code onError} and {@code onComplete} run on the fallback thread. While 1000
         * tasks wait there, new operations fail with
         * {@link com.monindo.protocol.bacnet.BACnetOverloadException BACnetOverloadException}.
         *
         * @param executor the executor
         * @return this builder
         */
        public Builder callbackExecutor(Executor executor) {
            nodeOptions.add("callbackExecutor");
            this.callbackExecutor = Objects.requireNonNull(executor, "executor");
            return this;
        }

        /**
         * The scheduler of the timeouts, the retries, the renewal of COV subscriptions and the cache. The application
         * owns it: the client never shuts it down. Its tasks are short, and never block. By default, one daemon thread
         * of the library.
         *
         * @param scheduler the scheduler
         * @return this builder
         */
        public Builder scheduler(ScheduledExecutorService scheduler) {
            nodeOptions.add("scheduler");
            this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
            return this;
        }

        /**
         * The factory of the receive thread, and of the threads that the library makes. By default, daemon threads
         * whose names start with {@code bacnet-}.
         *
         * @param factory the factory
         * @return this builder
         */
        public Builder threadFactory(ThreadFactory factory) {
            nodeOptions.add("threadFactory");
            this.threadFactory = Objects.requireNonNull(factory, "factory");
            return this;
        }

        /**
         * Where the client sends its diagnostic events. By default, the {@link System.Logger} named
         * {@code com.monindo.protocol.bacnet}.
         *
         * @param listener the listener
         * @return this builder
         */
        public Builder diagnosticListener(DiagnosticListener listener) {
            this.diagnosticListener = Objects.requireNonNull(listener, "listener");
            return this;
        }

        /**
         * Whether to log a report of each protocol anomaly: a frame that the client drops as malformed, or an answer
         * that does not belong to its exchange. Each report is one line on the {@link System.Logger}
         * {@code com.monindo.protocol.bacnet.anomaly}, at level WARNING: a sentence that asks you to open an issue,
         * then the report as JSON. The report holds the frame without its passwords, keys and texts, and with other
         * addresses in place of the real ones. The client sends nothing anywhere. The client logs a report one time for
         * the same anomaly of the same vendor, then at most one time an hour; it logs at most ten reports in a minute.
         * With {@link #node(BACnetNode)}, set it on the node instead. {@code false} by default.
         *
         * @param enabled {@code true} to log the reports
         * @return this builder
         */
        public Builder anomalyReports(boolean enabled) {
            nodeOptions.add("anomalyReports");
            this.anomalyReports = enabled;
            return this;
        }

        /**
         * Whether {@link BACnetClient#receivedMessages()} also gives the WriteGroup requests in the other
         * {@linkplain WriteGroupLayout layouts}. {@code false} by default: the client drops such a request, and a
         * diagnostic event names its layout.
         *
         * @param accept {@code true} to give these requests
         * @return this builder
         */
        public Builder acceptNonStandardWriteGroup(boolean accept) {
            this.acceptNonStandardWriteGroup = accept;
            return this;
        }

        /**
         * Makes the client. It is not connected: call {@link BACnetClient#connect()}.
         *
         * @return the client
         * @throws IllegalStateException if no way to listen was chosen, or the options do not agree: for example
         *                               {@link #device(int, String)} without {@link #vendor(int, String)}, or an
         *                               option of the node with {@link #node(BACnetNode)}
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
                String version = AnomalyReports.version(BACnetClient.class);
                identity = new DeviceIdentity(instance, deviceName, vendorId, vendorName, "bacnet-client", version,
                        version, null, null);
            }
            NodeSettings.Network network = new NodeSettings.Network(NodeSettings.literal(bindAddress), port,
                    NodeSettings.literal(broadcastAddress),
                    broadcastPort > 0 ? broadcastPort : (port == 0 ? BACnetAddress.DEFAULT_PORT : port),
                    multicastGroup);
            NodeSettings.Timers timers = new NodeSettings.Timers(apduTimeout, retries,
                    segmentTimeout != null ? segmentTimeout : apduTimeout);
            NodeSettings.Execution execution = new NodeSettings.Execution(callbackExecutor, scheduler, threadFactory,
                    diagnosticListener, anomalyReports);
            ClientConfig config = new ClientConfig(network, timers, execution, resolveTimeout, deviceCacheTtl,
                    defaultWritePriority, limits, secureConnect, identity, node, acceptNonStandardWriteGroup);
            return new DefaultBACnetClient(config);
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
