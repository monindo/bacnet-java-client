package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import com.monindo.protocol.bacnet.client.ReceivedMessage;
import com.monindo.protocol.bacnet.apdu.ServiceCodec;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import com.monindo.protocol.bacnet.type.COVSubscriptionSpecification;
import com.monindo.protocol.bacnet.type.COVNotificationMultipleRequest;
import com.monindo.protocol.bacnet.type.AuthResponse;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import java.util.function.Supplier;
import com.monindo.protocol.bacnet.ForeignDeviceEntry;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.apdu.CovCodec;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.support.AnomalyReports;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.support.RateLimiter;

import com.monindo.protocol.bacnet.AlarmSummary;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.ClientState;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.client.EventNotification;
import com.monindo.protocol.bacnet.EnrollmentFilter;
import com.monindo.protocol.bacnet.EnrollmentSummary;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.EventInformation;
import com.monindo.protocol.bacnet.EventState;
import com.monindo.protocol.bacnet.FileRecordResult;
import com.monindo.protocol.bacnet.FileStreamResult;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.RouterAnnouncement;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.client.ObjectLocation;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.TimeStamp;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.codec.ValueCodec;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.client.StatisticsSnapshot;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.node.internal.NodeRole;
import com.monindo.protocol.bacnet.node.internal.NodeSettings;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.tsm.TransactionManager;
import com.monindo.protocol.bacnet.tsm.TsmLimits;
import com.monindo.protocol.bacnet.tsm.TsmEvents;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * The {@link BACnetClient} implementation. Not part of the exported API: build it with {@link BACnetClient#builder()}.
 *
 * <p>The client is one role of a node ({@link DefaultBACnetNode}), its own or one shared with a server. The node owns
 * the link, decodes what arrives and calls the {@link Role}: responses go to the node's {@link TransactionManager};
 * I-Am, I-Have and COV and event notifications to discovery, the {@link CovManager} and the event publisher; the
 * other confirmed requests of a node without server are rejected with {@code unrecognized-service}. Nothing on that
 * path blocks.
 */
public final class DefaultBACnetClient implements BACnetClient {

    private static final int REPLIES_PER_SECOND = 20;
    private final ClientConfig config;
    private final ClientLimits limits;
    private final DecodeLimits decodeLimits;
    private final DefaultBACnetNode node;
    /** Whether the node is the client's own: it is then started and closed with the client. */
    private final boolean ownsNode;

    private final ScheduledExecutorService scheduler;
    private final CallbackDispatcher dispatcher;
    private final Role role = new Role();
    private final Events tsmEvents = new Events();
    private final Stats stats = new Stats();
    private final Diagnostics diagnostics;
    private final DeviceCache cache;
    private final RateLimiter iAmLimiter;
    private final CovManager cov;
    private final RequestEngine engine;
    private final Replies replies;
    private final DiscoveryServices discovery;
    private final PropertyServices properties;
    private final FileServices files;
    private final ObjectServices objects;
    private final AlarmServices alarms;
    private final DeviceServices devices;
    private final MessageServices messages;
    private final ObjectReader reader;
    private final ValueMonitors monitors;
    private final Object lifecycle = new Object();
    private volatile ClientState state = ClientState.NEW;
    private ScheduledFuture<?> sweeper;
    public DefaultBACnetClient(ClientConfig config) {
        this.config = Objects.requireNonNull(config, "config");
        this.limits = config.limits();
        this.decodeLimits = new DecodeLimits(limits.maxNestingDepth(), limits.maxDecodedValues());
        this.ownsNode = config.node() == null;
        this.node = ownsNode ? privateNode(config) : (DefaultBACnetNode) config.node();
        this.scheduler = node.scheduler();
        this.diagnostics = new Diagnostics(config.diagnosticListener(), node.callbackExecutor(),
                stats.eventsSuppressed::increment, stats.listenerFailures::increment,
                limits.maxDiagnosticEventsPerSecond());
        this.dispatcher = new CallbackDispatcher(node.callbackExecutor(), config.threadFactory(),
                config.diagnosticListener(), stats.eventsSuppressed::increment, stats.listenerFailures::increment,
                limits.maxDiagnosticEventsPerSecond());
        this.cache = new DeviceCache(limits.maxDeviceCacheEntries(), config.deviceCacheTtl());
        diagnostics.reporter(node::reported);
        AnomalyReports anomalies = node.anomalyReports();
        if (anomalies != null) {
            DeviceCache devices = cache;
            anomalies.library("bacnet-client", DefaultBACnetClient.class);
            anomalies.identities(peer -> identity(devices, peer));
        }
        this.iAmLimiter = new RateLimiter(limits.maxIAmPerSecond());
        BoundedSubscription.Hooks hooks = new BoundedSubscription.Hooks() {
            @Override
            public void dropped() {
                stats.covNotificationsDropped.increment();
            }

            @Override
            public void subscriberFailed() {
                diagnostics.callbackFailed("a Flow subscriber");
            }
        };
        // Discovered devices and received messages have no drop counter of their own.
        BoundedSubscription.Hooks otherHooks = new BoundedSubscription.Hooks() {
            @Override
            public void dropped() {
                hooks.dropped();
            }

            @Override
            public void subscriberFailed() {
                hooks.subscriberFailed();
            }

            @Override
            public void overloaded(int count) {
                stats.overloadRejections.add(count);
            }
        };
        HotPublisher<DiscoveredDevice> discovered = new HotPublisher<>(dispatcher, limits.notificationBufferSize(),
                limits.overflowPolicy(), limits.maxPublisherSubscribers(), otherHooks);
        HotPublisher<EventNotification> events = new HotPublisher<>(dispatcher, limits.notificationBufferSize(), limits.overflowPolicy(),
                limits.maxPublisherSubscribers(), new BoundedSubscription.Hooks() {
                    @Override
                    public void dropped() {
                        stats.eventNotificationsDropped.increment();
                    }

                    @Override
                    public void subscriberFailed() {
                        diagnostics.callbackFailed("a Flow subscriber");
                    }
                });
        this.cov = new CovManager(new CovRequester(), limits, dispatcher, scheduler, diagnostics, stats, hooks);
        this.engine = new RequestEngine(config, decodeLimits, node, stats, diagnostics, cache, tsmEvents,
                this::isConnected, dispatcher);
        this.replies = new Replies(this::link, stats, diagnostics, new RateLimiter(REPLIES_PER_SECOND));
        this.discovery = new DiscoveryServices(engine, limits, scheduler, stats, diagnostics, cache, discovered);
        this.properties = new PropertyServices(engine, config);
        this.files = new FileServices(engine);
        this.objects = new ObjectServices(engine);
        this.alarms = new AlarmServices(engine, stats, diagnostics, replies, events,
                new RateLimiter(limits.maxEventNotificationsPerSecond()));
        this.devices = new DeviceServices(engine, stats, diagnostics);
        this.messages = new MessageServices(engine, devices, stats, diagnostics, replies,
                new HotPublisher<>(dispatcher, limits.notificationBufferSize(), limits.overflowPolicy(),
                        limits.maxPublisherSubscribers(), otherHooks),
                new RateLimiter(limits.maxEventNotificationsPerSecond()), config.acceptNonStandardWriteGroup());
        this.reader = new ObjectReader(engine, properties, limits, stats, diagnostics);
        this.monitors = new ValueMonitors(properties, cov, engine, limits, dispatcher, scheduler, diagnostics, stats);
    }

    /** A node for this client alone, from the client's own options. */
    private static DefaultBACnetNode privateNode(ClientConfig c) {
        ClientLimits l = c.limits();
        return new DefaultBACnetNode(new NodeSettings(NodeSettings.literal(c.bindAddress()), c.port(),
                NodeSettings.literal(c.broadcastAddress()),
                c.broadcastPort(), c.secureConnect(), c.identity(), c.apduTimeout(), c.retries(), c.segmentTimeout(),
                tsmLimits(l), REPLIES_PER_SECOND, l.maxIAmPerSecond(), l.maxDiagnosticEventsPerSecond(),
                c.callbackExecutor(), c.scheduler(), c.threadFactory(), c.diagnosticListener(), "bacnet-",
                c.anomalyReports()));
    }

    /** What the device cache knows of the device at {@code peer}, for an anomaly report. */
    static AnomalyReports.PeerIdentity identity(DeviceCache cache, BACnetAddress peer) {
        return cache.byAddress(peer).map(d -> new AnomalyReports.PeerIdentity(d.device().instance(), d.vendorId(),
                d.maxApduLength(), switch (d.segmentation()) {
                    case BOTH -> "both";
                    case TRANSMIT -> "transmit";
                    case RECEIVE -> "receive";
                    case NONE -> "none";
                    case UNKNOWN -> null;
                }, -1, null, null, null, null)).orElse(null);
    }

    // ---- lifecycle ----------------------------------------------------------------------------------------------

    @Override
    public void connect() throws BACnetTransportException {
        synchronized (lifecycle) {
            if (state == ClientState.CLOSED) {
                throw new IllegalStateException("client closed");
            }
            if (state == ClientState.CONNECTED) {
                return;
            }
            node.attachClient(role);
            try {
                node.start();
            } catch (BACnetTransportException | RuntimeException e) {
                node.detach(role);
                throw e;
            }
            setState(ClientState.CONNECTED);
            if (sweeper == null) {
                long period = Math.max(1_000, config.deviceCacheTtl().toMillis() / 4);
                sweeper = scheduler.scheduleWithFixedDelay(cache::sweep, period, period, TimeUnit.MILLISECONDS);
            }
        }
        cov.onConnected();
        monitors.onConnected();
    }

    @Override
    public void disconnect() {
        synchronized (lifecycle) {
            if (state != ClientState.CONNECTED) {
                return;
            }
            setState(ClientState.DISCONNECTED);
        }
        cov.onDisconnected();
        monitors.onDisconnected();
        node.detach(role);
        if (ownsNode) {
            node.stop();
        }
        BACnetClosedException reason = new BACnetClosedException("client disconnected");
        node.failAll(reason, tsmEvents);
        failPending(reason);
    }

    @Override
    public void close() {
        synchronized (lifecycle) {
            if (state == ClientState.CLOSED) {
                return;
            }
        }
        dispatcher.closing();
        monitors.closeAll();
        cov.closeAll();
        disconnect();
        synchronized (lifecycle) {
            setState(ClientState.CLOSED);
            if (sweeper != null) {
                sweeper.cancel(false);
            }
        }
        failPending(new BACnetClosedException("client closed"));
        discovery.publisher().complete();
        alarms.publisher().complete();
        messages.publisher().complete();
        if (ownsNode) {
            node.close();
        } else if (node.anomalyReports() != null) {
            node.anomalyReports().identities(peer -> null); // the cache of a closed client is not kept
        }
    }

    private void setState(ClientState next) {
        ClientState previous = state;
        state = next;
        diagnostics.emit(Kind.STATE_CHANGED, null, previous + " -> " + next);
    }

    private void failPending(BACnetException reason) {
        engine.failResolutions(reason);
        discovery.failAll(reason);
    }

    /** The node's link while the client is connected, or {@code null}. */
    private Link link() {
        return state == ClientState.CONNECTED ? node.link() : null;
    }

    @Override
    public boolean isConnected() {
        return state == ClientState.CONNECTED;
    }

    @Override
    public ClientState getState() {
        return state;
    }

    @Override
    public StatisticsSnapshot statistics() {
        return stats.snapshot(node.inFlight(tsmEvents), node.queued(tsmEvents), cov.active(), cache.size());
    }

    /** The bound local address, or {@code null} when not connected (tests and diagnostics). */
    public InetSocketAddress localAddress() {
        return state == ClientState.CONNECTED ? node.boundAddress() : null;
    }

    // ---- discovery ----------------------------------------------------------------------------------------------

    @Override
    public CompletionStage<List<DiscoveredDevice>> discover(Duration window) {
        return discovery.discover(window);
    }

    @Override
    public CompletionStage<List<DiscoveredDevice>> discover(int lowInstance, int highInstance, Duration window) {
        return discovery.discover(lowInstance, highInstance, window);
    }

    @Override
    public CompletionStage<List<DiscoveredDevice>> discoverNetwork(int network, Duration window) {
        return discovery.discoverNetwork(network, window);
    }

    @Override
    public CompletionStage<List<RouterAnnouncement>> discoverRouters(Duration window) {
        return discovery.discoverRouters(window);
    }

    @Override
    public CompletionStage<Optional<NetworkNumber>> discoverNetworkNumber(Duration window) {
        return discovery.discoverNetworkNumber(window);
    }

    @Override
    public CompletionStage<List<ObjectLocation>> whoHas(ObjectIdentifier object, Duration window) {
        return discovery.whoHas(object, window);
    }

    @Override
    public CompletionStage<List<ObjectLocation>> whoHas(String objectName, Duration window) {
        return discovery.whoHas(objectName, window);
    }

    @Override
    public Flow.Publisher<DiscoveredDevice> discoveredDevices() {
        return discovery.publisher();
    }

    @Override
    public Flow.Publisher<EventNotification> eventNotifications() {
        return alarms.publisher();
    }

    @Override
    public Optional<DiscoveredDevice> knownDevice(DeviceIdentifier device) {
        return cache.get(Objects.requireNonNull(device, "device"));
    }

    @Override
    public void registerDevice(DeviceIdentifier device, BACnetAddress address, int maxApduLength) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(address, "address");
        ApduCodec.maxApduCode(maxApduLength);
        if (!cache.putStatic(new DiscoveredDevice(device, address, maxApduLength, Segmentation.UNKNOWN, -1,
                Instant.now()))) {
            throw new IllegalStateException("device cache full of static registrations");
        }
    }

    @Override
    public void forgetDevice(DeviceIdentifier device) {
        cache.remove(Objects.requireNonNull(device, "device"));
    }

    @Override
    public CompletionStage<DiscoveredDevice> resolve(DeviceIdentifier device) {
        return engine.resolveInternal(Objects.requireNonNull(device, "device")).copy();
    }

    // ---- services (each in its own class) ----------------------------------------------------------------------

    @Override
    public CompletionStage<BACnetValue> readProperty(DeviceIdentifier device, ObjectIdentifier object,
                                                     PropertyReference property) {
        return properties.readProperty(device, object, property);
    }

    @Override
    public CompletionStage<List<PropertyResult>> readPropertyMultiple(DeviceIdentifier device,
                                                                      List<ReadAccessSpecification> specifications) {
        return properties.readPropertyMultiple(device, specifications);
    }

    @Override
    public CompletionStage<List<ObjectIdentifier>> readObjectList(DeviceIdentifier device) {
        return reader.readObjectList(device);
    }

    @Override
    public CompletionStage<List<PropertyResult>> readBatch(DeviceIdentifier device,
                                                           List<ReadAccessSpecification> specifications) {
        return reader.readBatch(device, specifications);
    }

    @Override
    public Flow.Publisher<ValueUpdate> monitor(DeviceIdentifier device, ObjectIdentifier object,
                                               PropertyReference property, MonitorOptions options) {
        return monitors.publisher(device, object, property, options);
    }

    @Override
    public CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object,
                                               PropertyReference property, BACnetValue value, Priority priority) {
        return properties.writeProperty(device, object, property, value, priority);
    }

    @Override
    public CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object,
                                               PropertyReference property, BACnetValue value) {
        return properties.writeProperty(device, object, property, value);
    }

    @Override
    public CompletionStage<Void> writePropertyMultiple(DeviceIdentifier device,
                                                       List<WriteAccessSpecification> specifications) {
        return properties.writePropertyMultiple(device, specifications);
    }

    @Override
    public CompletionStage<ReadRangeResult> readRange(DeviceIdentifier device, ObjectIdentifier object,
                                                      PropertyReference property, RangeSpec range) {
        return properties.readRange(device, object, property, range);
    }

    @Override
    public CompletionStage<FileStreamResult> atomicReadFile(DeviceIdentifier device, ObjectIdentifier file,
                                                            long startPosition, long count) {
        return files.atomicReadFile(device, file, startPosition, count);
    }

    @Override
    public CompletionStage<FileRecordResult> atomicReadFileRecords(DeviceIdentifier device, ObjectIdentifier file,
                                                                   long startRecord, long count) {
        return files.atomicReadFileRecords(device, file, startRecord, count);
    }

    @Override
    public CompletionStage<Long> atomicWriteFile(DeviceIdentifier device, ObjectIdentifier file, long startPosition,
                                                 byte[] data) {
        return files.atomicWriteFile(device, file, startPosition, data);
    }

    @Override
    public CompletionStage<Long> atomicWriteFileRecords(DeviceIdentifier device, ObjectIdentifier file,
                                                        long startRecord, List<byte[]> records) {
        return files.atomicWriteFileRecords(device, file, startRecord, records);
    }

    @Override
    public CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectType type,
                                                          List<PropertyValue> initialValues) {
        return objects.createObject(device, type, initialValues);
    }

    @Override
    public CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectIdentifier object,
                                                          List<PropertyValue> initialValues) {
        return objects.createObject(device, object, initialValues);
    }

    @Override
    public CompletionStage<Void> deleteObject(DeviceIdentifier device, ObjectIdentifier object) {
        return objects.deleteObject(device, object);
    }

    @Override
    public CompletionStage<Void> addListElement(DeviceIdentifier device, ObjectIdentifier object,
                                                PropertyReference property, BACnetValue elements) {
        return messages.changeList(device, ServiceChoice.ADD_LIST_ELEMENT, object, property, elements);
    }

    @Override
    public CompletionStage<Void> removeListElement(DeviceIdentifier device, ObjectIdentifier object,
                                                   PropertyReference property, BACnetValue elements) {
        return messages.changeList(device, ServiceChoice.REMOVE_LIST_ELEMENT, object, property, elements);
    }

    @Override
    public Flow.Publisher<CovNotification> subscribeCovMultiple(DeviceIdentifier device,
            List<COVSubscriptionSpecification> specifications, CovOptions options) {
        return cov.publisher(device, specifications, options);
    }

    @Override
    public Flow.Publisher<ReceivedMessage> receivedMessages() {
        return messages.publisher();
    }

    @Override
    public CompletionStage<PrivateTransfer> privateTransfer(DeviceIdentifier device, PrivateTransfer request) {
        return messages.privateTransfer(device, request);
    }

    @Override
    public CompletionStage<Void> sendPrivateTransfer(DeviceIdentifier device, PrivateTransfer request) {
        return messages.sendPrivateTransfer(device, request);
    }

    @Override
    public CompletionStage<Void> textMessage(DeviceIdentifier device, TextMessage message) {
        return messages.textMessage(device, message);
    }

    @Override
    public CompletionStage<Void> sendTextMessage(DeviceIdentifier device, TextMessage message) {
        return messages.sendTextMessage(device, message);
    }

    @Override
    public CompletionStage<Void> lifeSafetyOperation(DeviceIdentifier device, LifeSafetyOperationRequest request) {
        return messages.lifeSafetyOperation(device, request);
    }

    @Override
    public CompletionStage<Void> writeGroup(DeviceIdentifier device, WriteGroupRequest request) {
        return messages.writeGroup(device, request, WriteGroupLayout.STANDARD);
    }

    @Override
    public CompletionStage<Void> writeGroup(DeviceIdentifier device, WriteGroupRequest request,
                                            WriteGroupLayout layout) {
        return messages.writeGroup(device, request, layout);
    }

    @Override
    public CompletionStage<Void> broadcastWriteGroup(WriteGroupRequest request, WriteGroupLayout layout) {
        return messages.broadcastWriteGroup(request, layout);
    }

    @Override
    public CompletionStage<Void> broadcastWriteGroup(WriteGroupRequest request) {
        return messages.broadcastWriteGroup(request, WriteGroupLayout.STANDARD);
    }

    @Override
    public CompletionStage<Void> broadcastWhoAmI(WhoAmIRequest request) {
        return messages.broadcastWhoAmI(request);
    }

    @Override
    public CompletionStage<Void> broadcastYouAre(YouAreRequest request) {
        return messages.broadcastYouAre(request);
    }

    @Override
    public CompletionStage<Void> auditNotification(DeviceIdentifier device, AuditNotificationRequest request) {
        return messages.auditNotification(device, request);
    }

    @Override
    public CompletionStage<Void> sendAuditNotification(DeviceIdentifier device, AuditNotificationRequest request) {
        return messages.sendAuditNotification(device, request);
    }

    @Override
    public CompletionStage<AuditLogQueryAck> auditLogQuery(DeviceIdentifier device, AuditLogQueryRequest request) {
        return messages.auditLogQuery(device, request);
    }

    @Override
    public CompletionStage<AuthResponse> authRequest(DeviceIdentifier device, AuthRequest request) {
        return messages.authRequest(device, request);
    }

    @Override
    public CompletionStage<EventInformation> getEventInformation(DeviceIdentifier device,
                                                                 ObjectIdentifier lastReceived) {
        return alarms.getEventInformation(device, lastReceived);
    }

    @Override
    public CompletionStage<List<AlarmSummary>> getAlarmSummary(DeviceIdentifier device) {
        return alarms.getAlarmSummary(device);
    }

    @Override
    public CompletionStage<List<EnrollmentSummary>> getEnrollmentSummary(DeviceIdentifier device,
                                                                         EnrollmentFilter filter) {
        return alarms.getEnrollmentSummary(device, filter);
    }

    @Override
    public CompletionStage<Void> acknowledgeAlarm(DeviceIdentifier device, long processId,
                                                  ObjectIdentifier eventObject, EventState stateAcknowledged,
                                                  TimeStamp timeStamp, String source,
                                                  TimeStamp timeOfAcknowledgment) {
        return alarms.acknowledgeAlarm(device, processId, eventObject, stateAcknowledged, timeStamp, source, timeOfAcknowledgment);
    }

    @Override
    public CompletionStage<Void> deviceCommunicationControl(DeviceIdentifier device, CommunicationState state,
                                                           Duration duration, char[] password) {
        return devices.deviceCommunicationControl(device, state, duration, password);
    }

    @Override
    public CompletionStage<Void> reinitializeDevice(DeviceIdentifier device, ReinitializedState state,
                                                   char[] password) {
        return devices.reinitializeDevice(device, state, password);
    }

    @Override
    public CompletionStage<Void> timeSynchronization(DeviceIdentifier device, LocalDateTime localTime) {
        return devices.timeSynchronization(device, localTime);
    }

    @Override
    public CompletionStage<Void> utcTimeSynchronization(DeviceIdentifier device, Instant time) {
        return devices.utcTimeSynchronization(device, time);
    }

    @Override
    public CompletionStage<Void> broadcastTimeSynchronization(LocalDateTime localTime) {
        return devices.broadcastTimeSynchronization(localTime);
    }

    @Override
    public CompletionStage<Void> broadcastUtcTimeSynchronization(Instant time) {
        return devices.broadcastUtcTimeSynchronization(time);
    }

    @Override
    public CompletionStage<List<BroadcastDistributionEntry>> readBroadcastDistributionTable(InetSocketAddress bbmd) {
        return manage(() -> node.readDistributionTable(bbmd));
    }

    @Override
    public CompletionStage<Void> writeBroadcastDistributionTable(InetSocketAddress bbmd,
                                                                 List<BroadcastDistributionEntry> table) {
        return manage(() -> node.writeDistributionTable(bbmd, table));
    }

    @Override
    public CompletionStage<List<ForeignDeviceEntry>> readForeignDeviceTable(InetSocketAddress bbmd) {
        return manage(() -> node.readForeignDevices(bbmd));
    }

    @Override
    public CompletionStage<Void> deleteForeignDeviceEntry(InetSocketAddress bbmd, InetSocketAddress entry) {
        return manage(() -> node.deleteForeignDevice(bbmd, entry));
    }

    private <T> CompletionStage<T> manage(Supplier<CompletionStage<T>> request) {
        BACnetException refused = engine.refusal();
        if (refused != null) {
            return CompletableFuture.failedFuture(refused);
        }
        if (engine.isSaturated()) {
            return engine.refuseSaturated();
        }
        // The node completes on the receive or timer thread when the callback executor refuses it.
        CompletableFuture<T> result = new CompletableFuture<>();
        dispatcher.whenDone(request.get().toCompletableFuture(), (value, error) -> {
            if (error == null) {
                result.complete(value);
            } else {
                result.completeExceptionally(RequestEngine.unwrap(error));
            }
        });
        return result;
    }

    // ---- COV ----------------------------------------------------------------------------------------------------

    @Override
    public Flow.Publisher<CovNotification> subscribeCov(DeviceIdentifier device, ObjectIdentifier object,
                                                        CovOptions options) {
        return cov.publisher(device, object, options);
    }

    private final class CovRequester implements CovManager.Requester {
        @Override
        public CompletableFuture<DiscoveredDevice> confirmed(DeviceIdentifier device, int serviceChoice,
                                                             Function<DiscoveredDevice, byte[]> encoder) {
            return engine.request(device, serviceChoice, encoder, (binding, params) -> {
                if (params != null) {
                    throw new BACnetProtocolException("ComplexACK where a SimpleACK was expected");
                }
                return binding;
            });
        }

        @Override
        public boolean isConnected() {
            return DefaultBACnetClient.this.isConnected();
        }

        @Override
        public Optional<DiscoveredDevice> binding(DeviceIdentifier device) {
            return cache.get(device);
        }
    }

    // ---- what the node calls (receive thread) ---------------------------------------------------------------------

    private void drop(Kind kind, BACnetAddress peer, String detail) {
        stats.datagramsDropped.increment();
        diagnostics.emit(kind, peer, detail);
    }

    private final class Role implements NodeRole {
        @Override
        public void datagramReceived() {
            stats.datagramsReceived.increment();
        }

        @Override
        public void datagramDropped() {
            stats.datagramsDropped.increment();
        }

        @Override
        public void routerAnnounced(BACnetAddress router, List<Integer> networks) {
            discovery.onRouter(router, networks);
        }

        @Override
        public void networkNumberReported(NetworkNumber reported) {
            discovery.onNetworkNumber(reported);
        }

        @Override
        public void drop(Kind kind, BACnetAddress peer, String detail) {
            DefaultBACnetClient.this.drop(kind, peer, detail);
        }

        @Override
        public void networkError(BACnetAddress peer, String detail) {
            stats.networkErrors.increment();
            diagnostics.emit(Kind.NETWORK_ERROR, peer, detail);
        }

        @Override
        public void openFailed() {
            stats.networkErrors.increment();
        }

        @Override
        public void stateChanged(String detail) {
            diagnostics.emit(Kind.STATE_CHANGED, null, detail);
        }

        @Override
        public void bvlcNak(int code, BACnetAddress to) {
            // Replies are rate-limited: they could be reflected to a spoofed source.
            replies.send(BvlcCodec.result(code), to, true);
        }

        @Override
        public void confirmedRequest(BACnetAddress source, Apdu.ConfirmedRequest request) {
            onConfirmedRequest(source, request);
        }

        @Override
        public void unconfirmedRequest(BACnetAddress source, Apdu.UnconfirmedRequest request) {
            onUnconfirmedRequest(source, request);
        }

        @Override
        public TsmEvents tsmEvents() {
            return tsmEvents;
        }

        @Override
        public void nodeClosing() {
            close();
        }
    }

    private void onConfirmedRequest(BACnetAddress source, Apdu.ConfirmedRequest c) {
        if (c.segmented()) {
            replies.reply(source, new Apdu.Abort(true, c.invokeId(), (int) AbortReason.SEGMENTATION_NOT_SUPPORTED.value()),
                    true);
            return;
        }
        if (c.serviceChoice() == ServiceChoice.CONFIRMED_EVENT_NOTIFICATION && alarms.publisher().subscriberCount() > 0) {
            alarms.onConfirmed(source, c);
            return;
        }
        if (messages.onConfirmed(source, c, decodeLimits)) {
            return;
        }
        boolean multiple = c.serviceChoice() == ServiceChoice.CONFIRMED_COV_NOTIFICATION_MULTIPLE;
        if (c.serviceChoice() != ServiceChoice.CONFIRMED_COV_NOTIFICATION && !multiple) {
            diagnostics.emit(Kind.REQUEST_REJECTED, source, "confirmed service " + c.serviceChoice());
            replies.reply(source, new Apdu.Reject(c.invokeId(), (int) RejectReason.UNRECOGNIZED_SERVICE.value()), true);
            return;
        }
        boolean subscribed;
        try {
            subscribed = multiple
                    ? cov.onNotification(source, ServiceCodec.decode(COVNotificationMultipleRequest.TYPE,
                            c.parameters(), decodeLimits), true)
                    : cov.onNotification(source, CovCodec.decodeCovNotification(c.parameters(), decodeLimits), true);
        } catch (DecodeException e) {
            drop(Kind.MALFORMED_DATAGRAM, source, "ConfirmedCOVNotification: " + e.getMessage());
            replies.reply(source, new Apdu.Reject(c.invokeId(), (int) e.rejectReason().value()), true);
            return;
        }
        if (subscribed) {
            replies.reply(source, new Apdu.SimpleAck(c.invokeId(), c.serviceChoice()), false);
        } else {
            ByteWriter w = new ByteWriter(8);
            ValueCodec.writeUnsigned(w, 9, false, ErrorClass.SERVICES.value());
            ValueCodec.writeUnsigned(w, 9, false, ErrorCode.UNKNOWN_SUBSCRIPTION.value());
            replies.reply(source, new Apdu.Error(c.invokeId(), c.serviceChoice(), w.toByteArray()), true);
        }
    }

    private void onUnconfirmedRequest(BACnetAddress source, Apdu.UnconfirmedRequest u) {
        try {
            switch (u.serviceChoice()) {
                case ServiceChoice.I_AM -> {
                    if (!iAmLimiter.tryAcquire()) {
                        drop(Kind.RATE_LIMITED, source, "I-Am rate limit");
                        return;
                    }
                    discovery.onIAm(source, DiscoveryCodec.decodeIAm(u.parameters(), decodeLimits));
                }
                case ServiceChoice.I_HAVE -> discovery.onIHave(source, DiscoveryCodec.decodeIHave(u.parameters(), decodeLimits));
                case ServiceChoice.UNCONFIRMED_COV_NOTIFICATION ->
                        cov.onNotification(source, CovCodec.decodeCovNotification(u.parameters(), decodeLimits), false);
                case ServiceChoice.UNCONFIRMED_EVENT_NOTIFICATION -> alarms.onUnconfirmed(source, u.parameters());
                case ServiceChoice.UNCONFIRMED_COV_NOTIFICATION_MULTIPLE -> cov.onNotification(source,
                        ServiceCodec.decode(COVNotificationMultipleRequest.TYPE, u.parameters(), decodeLimits), false);
                // Messages; Who-Is, Who-Has, time synchronisation and unknown services are not served by a client.
                default -> messages.onUnconfirmed(source, u, decodeLimits);
            }
        } catch (DecodeException e) {
            // Malformed unconfirmed requests are discarded silently on the wire.
            drop(Kind.MALFORMED_DATAGRAM, source, ServiceChoice.unconfirmedName(u.serviceChoice()) + ": "
                    + e.getMessage());
        }
    }

    // ---- event plumbing -----------------------------------------------------------------------------------------

    private final class Events implements TsmEvents {
        @Override
        public void retry(BACnetAddress peer, int attempt) {
            stats.retries.increment();
        }

        @Override
        public void timeout(BACnetAddress peer) {
            stats.timeouts.increment();
        }

        @Override
        public void unsolicitedResponse(BACnetAddress peer, String what) {
            stats.unsolicitedResponses.increment();
            diagnostics.emit(Kind.UNSOLICITED_RESPONSE, peer, what);
        }

        @Override
        public void serviceMismatch(BACnetAddress peer, int expected, int received) {
            stats.unsolicitedResponses.increment();
            diagnostics.emit(Kind.SERVICE_MISMATCH, peer, "expected service " + expected + ", got " + received);
        }

        @Override
        public void segmentationFailure(BACnetAddress peer, String what) {
            diagnostics.emit(Kind.SEGMENTATION_FAILURE, peer, what);
        }

        @Override
        public void breaker(BACnetAddress peer, boolean open) {
            diagnostics.emit(Kind.BREAKER, peer, open ? "device skipped after repeated timeouts" : "device tried again");
        }

        @Override
        public void overload(BACnetAddress peer, String what) {
            stats.overloadRejections.increment();
            diagnostics.emit(Kind.OVERLOAD, peer, what);
        }

        @Override
        public void sent() {
            stats.datagramsSent.increment();
        }

        @Override
        public void sendFailed(BACnetAddress peer, Exception e) {
            stats.networkErrors.increment();
            diagnostics.emit(Kind.NETWORK_ERROR, peer, "send failed: " + e.getClass().getSimpleName());
        }
    }

    /** The transaction manager's bounds, taken from the client limits (no default of its own). */
    static TsmLimits tsmLimits(ClientLimits l) {
        return new TsmLimits(l.maxApduLengthAccepted(), l.maxSegmentsAccepted(), l.windowSize(),
                l.maxInFlightPerDevice(), l.maxQueuedPerDevice(), l.maxInFlightTotal(), l.maxNestingDepth(),
                l.maxDecodedValues(), l.breakerThreshold(), l.breakerOpenDuration(), l.maxQueuedTotal());
    }
}
