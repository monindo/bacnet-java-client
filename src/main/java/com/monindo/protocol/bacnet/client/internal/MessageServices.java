package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.type.WriteGroupLayout;
import com.monindo.protocol.bacnet.apdu.WriteGroupCodec;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.support.RateLimiter;
import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.apdu.ServiceCodec;
import com.monindo.protocol.bacnet.client.ReceivedMessage;
import com.monindo.protocol.bacnet.codec.DecodeException;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.type.AuditLogQueryAck;
import com.monindo.protocol.bacnet.type.AuditLogQueryRequest;
import com.monindo.protocol.bacnet.type.AuditNotificationRequest;
import com.monindo.protocol.bacnet.type.AuthRequest;
import com.monindo.protocol.bacnet.type.AuthResponse;
import com.monindo.protocol.bacnet.type.Datatype;
import com.monindo.protocol.bacnet.type.LifeSafetyOperationRequest;
import com.monindo.protocol.bacnet.type.ListElementRequest;
import com.monindo.protocol.bacnet.type.PrivateTransfer;
import com.monindo.protocol.bacnet.type.TextMessage;
import com.monindo.protocol.bacnet.type.WhoAmIRequest;
import com.monindo.protocol.bacnet.type.WriteGroupRequest;
import com.monindo.protocol.bacnet.type.YouAreRequest;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletionStage;

/**
 * The list element, private transfer, text message, write group, life safety, device assignment, audit and
 * authorization services: requests, and the messages devices send on their own.
 */
final class MessageServices {

    /** Parameter capacity of an unconfirmed service: one APDU of the largest size, without its header. */
    private static final int UNCONFIRMED_CAPACITY = 1470;

    private final RequestEngine engine;
    private final DeviceServices devices;
    private final Stats stats;
    private final Diagnostics diagnostics;
    private final Replies replies;
    private final HotPublisher<ReceivedMessage> received;
    private final RateLimiter limiter;
    private final boolean acceptNonStandardWriteGroup;

    MessageServices(RequestEngine engine, DeviceServices devices, Stats stats, Diagnostics diagnostics,
                    Replies replies, HotPublisher<ReceivedMessage> received, RateLimiter limiter,
                    boolean acceptNonStandardWriteGroup) {
        this.engine = engine;
        this.devices = devices;
        this.stats = stats;
        this.diagnostics = diagnostics;
        this.replies = replies;
        this.received = received;
        this.limiter = limiter;
        this.acceptNonStandardWriteGroup = acceptNonStandardWriteGroup;
    }

    HotPublisher<ReceivedMessage> publisher() {
        return received;
    }

    // ---- requests -----------------------------------------------------------------------------------------------

    CompletionStage<Void> changeList(DeviceIdentifier device, int service, ObjectIdentifier object,
                                     PropertyReference property, BACnetValue elements) {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(elements, "elements");
        OptionalLong index = property.arrayIndex();
        return confirmed(device, service, ListElementRequest.TYPE, new ListElementRequest(object, property.property(),
                index.isPresent() ? Optional.of(index.getAsLong()) : Optional.empty(), elements));
    }

    <T> CompletionStage<Void> confirmed(DeviceIdentifier device, int service, Datatype<T> type, T parameters) {
        Objects.requireNonNull(parameters, "parameters");
        return engine.request(device, service, d -> ServiceCodec.encode(type, parameters, engine.capacity(d)),
                RequestEngine.simpleAck(null));
    }

    private <T, R> CompletionStage<R> exchange(DeviceIdentifier device, int service, Datatype<T> type, T parameters,
                                               Datatype<R> answer) {
        Objects.requireNonNull(parameters, "parameters");
        return engine.request(device, service, d -> ServiceCodec.encode(type, parameters, engine.capacity(d)),
                RequestEngine.complexAck(ServiceChoice.confirmedName(service),
                        (d, params) -> ServiceCodec.decode(answer, params, engine.decodeLimits())));
    }

    CompletionStage<PrivateTransfer> privateTransfer(DeviceIdentifier device, PrivateTransfer request) {
        return exchange(device, ServiceChoice.CONFIRMED_PRIVATE_TRANSFER, PrivateTransfer.TYPE, request,
                PrivateTransfer.TYPE).toCompletableFuture().thenCompose(ack -> {
            if (ack.vendorId() != request.vendorId() || ack.serviceNumber() != request.serviceNumber()) {
                return java.util.concurrent.CompletableFuture.failedFuture(new BACnetProtocolException(
                        "PrivateTransfer-ACK does not echo the request"));
            }
            return java.util.concurrent.CompletableFuture.completedFuture(ack);
        });
    }

    CompletionStage<Void> sendPrivateTransfer(DeviceIdentifier device, PrivateTransfer request) {
        return send(device, ServiceChoice.UNCONFIRMED_PRIVATE_TRANSFER, PrivateTransfer.TYPE, request);
    }

    CompletionStage<Void> textMessage(DeviceIdentifier device, TextMessage message) {
        return confirmed(device, ServiceChoice.CONFIRMED_TEXT_MESSAGE, TextMessage.TYPE, message);
    }

    CompletionStage<Void> sendTextMessage(DeviceIdentifier device, TextMessage message) {
        return send(device, ServiceChoice.UNCONFIRMED_TEXT_MESSAGE, TextMessage.TYPE, message);
    }

    CompletionStage<Void> lifeSafetyOperation(DeviceIdentifier device, LifeSafetyOperationRequest request) {
        return confirmed(device, ServiceChoice.LIFE_SAFETY_OPERATION, LifeSafetyOperationRequest.TYPE, request);
    }

    CompletionStage<Void> writeGroup(DeviceIdentifier device, WriteGroupRequest request, WriteGroupLayout layout) {
        return devices.unicastUnconfirmed(device, ServiceChoice.WRITE_GROUP,
                writeGroupParameters(request, layout, "device " + device.instance()));
    }

    CompletionStage<Void> broadcastWriteGroup(WriteGroupRequest request, WriteGroupLayout layout) {
        return devices.broadcastUnconfirmed(ServiceChoice.WRITE_GROUP,
                writeGroupParameters(request, layout, "a broadcast"));
    }

    private byte[] writeGroupParameters(WriteGroupRequest request, WriteGroupLayout layout, String target) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(layout, "layout");
        if (layout != WriteGroupLayout.STANDARD) {
            diagnostics.emit(Kind.NON_STANDARD_ENCODING, null, "write-group " + request.groupNumber() + " to " + target
                    + " sent in a non-standard layout: " + layout.description());
        }
        return WriteGroupCodec.encode(request, layout, UNCONFIRMED_CAPACITY);
    }

    CompletionStage<Void> broadcastWhoAmI(WhoAmIRequest request) {
        return broadcast(ServiceChoice.WHO_AM_I, WhoAmIRequest.TYPE, request);
    }

    CompletionStage<Void> broadcastYouAre(YouAreRequest request) {
        return broadcast(ServiceChoice.YOU_ARE, YouAreRequest.TYPE, request);
    }

    CompletionStage<Void> auditNotification(DeviceIdentifier device, AuditNotificationRequest request) {
        return confirmed(device, ServiceChoice.CONFIRMED_AUDIT_NOTIFICATION, AuditNotificationRequest.TYPE, request);
    }

    CompletionStage<Void> sendAuditNotification(DeviceIdentifier device, AuditNotificationRequest request) {
        return send(device, ServiceChoice.UNCONFIRMED_AUDIT_NOTIFICATION, AuditNotificationRequest.TYPE, request);
    }

    CompletionStage<AuditLogQueryAck> auditLogQuery(DeviceIdentifier device, AuditLogQueryRequest request) {
        return exchange(device, ServiceChoice.AUDIT_LOG_QUERY, AuditLogQueryRequest.TYPE, request,
                AuditLogQueryAck.TYPE);
    }

    CompletionStage<AuthResponse> authRequest(DeviceIdentifier device, AuthRequest request) {
        return exchange(device, ServiceChoice.AUTH_REQUEST, AuthRequest.TYPE, request, AuthResponse.TYPE);
    }

    private <T> CompletionStage<Void> send(DeviceIdentifier device, int service, Datatype<T> type, T parameters) {
        Objects.requireNonNull(parameters, "parameters");
        return devices.unicastUnconfirmed(device, service,
                ServiceCodec.encode(type, parameters, UNCONFIRMED_CAPACITY));
    }

    private <T> CompletionStage<Void> broadcast(int service, Datatype<T> type, T parameters) {
        Objects.requireNonNull(parameters, "parameters");
        return devices.broadcastUnconfirmed(service, ServiceCodec.encode(type, parameters, UNCONFIRMED_CAPACITY));
    }

    // ---- what devices send --------------------------------------------------------------------------------------

    /** The datatype of a confirmed service the client reports, or {@code null}. */
    private static Datatype<?> confirmedContent(int service) {
        return switch (service) {
            case ServiceChoice.CONFIRMED_PRIVATE_TRANSFER -> PrivateTransfer.TYPE;
            case ServiceChoice.CONFIRMED_TEXT_MESSAGE -> TextMessage.TYPE;
            case ServiceChoice.CONFIRMED_AUDIT_NOTIFICATION -> AuditNotificationRequest.TYPE;
            default -> null;
        };
    }

    private static Datatype<?> unconfirmedContent(int service) {
        return switch (service) {
            case ServiceChoice.UNCONFIRMED_PRIVATE_TRANSFER -> PrivateTransfer.TYPE;
            case ServiceChoice.UNCONFIRMED_TEXT_MESSAGE -> TextMessage.TYPE;
            case ServiceChoice.WRITE_GROUP -> WriteGroupRequest.TYPE;
            case ServiceChoice.UNCONFIRMED_AUDIT_NOTIFICATION -> AuditNotificationRequest.TYPE;
            case ServiceChoice.WHO_AM_I -> WhoAmIRequest.TYPE;
            case ServiceChoice.YOU_ARE -> YouAreRequest.TYPE;
            default -> null;
        };
    }

    /** Answers a confirmed message; {@code false} when the client does not take it (nobody listens, or not one). */
    boolean onConfirmed(BACnetAddress source, Apdu.ConfirmedRequest c, DecodeLimits limits) {
        Datatype<?> type = confirmedContent(c.serviceChoice());
        if (type == null || received.subscriberCount() == 0) {
            return false;
        }
        if (!limiter.tryAcquire()) {
            stats.overloadRejections.increment();
            diagnostics.emit(Kind.RATE_LIMITED, source, "message rate limit");
            return true; // dropped: the sender retries
        }
        try {
            Object content = ServiceCodec.decode(type, c.parameters(), limits);
            received.publish(new ReceivedMessage(source, true, content));
            if (content instanceof PrivateTransfer t) {
                byte[] ack = ServiceCodec.encode(PrivateTransfer.TYPE,
                        new PrivateTransfer(t.vendorId(), t.serviceNumber(), Optional.empty()), 32);
                replies.reply(source, new Apdu.ComplexAck(false, false, c.invokeId(), 0, 0, c.serviceChoice(), ack),
                        false);
            } else {
                replies.reply(source, new Apdu.SimpleAck(c.invokeId(), c.serviceChoice()), false);
            }
        } catch (DecodeException e) {
            diagnostics.emit(Kind.MALFORMED_DATAGRAM, source, ServiceChoice.confirmedName(c.serviceChoice()) + ": "
                    + e.getMessage());
            replies.reply(source, new Apdu.Reject(c.invokeId(), (int) e.rejectReason().value()), true);
        }
        return true;
    }

    void onUnconfirmed(BACnetAddress source, Apdu.UnconfirmedRequest u, DecodeLimits limits) throws DecodeException {
        Datatype<?> type = unconfirmedContent(u.serviceChoice());
        if (type == null || received.subscriberCount() == 0) {
            return;
        }
        if (!limiter.tryAcquire()) {
            diagnostics.emit(Kind.RATE_LIMITED, source, "message rate limit");
            return;
        }
        received.publish(new ReceivedMessage(source, false, u.serviceChoice() == ServiceChoice.WRITE_GROUP
                ? writeGroupContent(source, u.parameters(), limits)
                : ServiceCodec.decode(type, u.parameters(), limits)));
    }

    private WriteGroupRequest writeGroupContent(BACnetAddress source, byte[] parameters, DecodeLimits limits)
            throws DecodeException {
        WriteGroupCodec.Decoded decoded = WriteGroupCodec.decode(parameters, acceptNonStandardWriteGroup, limits);
        if (decoded.layout() != WriteGroupLayout.STANDARD) {
            diagnostics.emit(Kind.NON_STANDARD_ENCODING, source, "write-group accepted in a non-standard layout: "
                    + decoded.layout().description());
        }
        return decoded.request();
    }
}
