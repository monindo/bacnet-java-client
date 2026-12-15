package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.DeviceManagementCodec;
import com.monindo.protocol.bacnet.apdu.Password;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.Diagnostics;
import com.monindo.protocol.bacnet.transport.Link;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * DeviceCommunicationControl, ReinitializeDevice and time synchronisation.
 */
final class DeviceServices {

    private final RequestEngine engine;
    private final Stats stats;
    private final Diagnostics diagnostics;

    DeviceServices(RequestEngine engine, Stats stats, Diagnostics diagnostics) {
        this.engine = engine;
        this.stats = stats;
        this.diagnostics = diagnostics;
    }

    CompletionStage<Void> deviceCommunicationControl(DeviceIdentifier device, CommunicationState state,
                                                           Duration duration, char[] password) {
        Objects.requireNonNull(state, "state");
        int minutes = -1;
        if (duration != null) {
            if (state == CommunicationState.ENABLED) {
                throw new IllegalArgumentException("a time duration applies to a disabled state only");
            }
            if (duration.isNegative() || duration.isZero() || duration.toSecondsPart() != 0
                    || duration.toNanosPart() != 0 || duration.toMinutes() > 0xFFFF) {
                throw new IllegalArgumentException("time duration must be 1..65535 whole minutes");
            }
            minutes = (int) duration.toMinutes();
        }
        int m = minutes;
        return passwordProtected(device, ServiceChoice.DEVICE_COMMUNICATION_CONTROL, password,
                pw -> DeviceManagementCodec.encodeDeviceCommunicationControl(m, state.value(), pw));
    }

    CompletionStage<Void> reinitializeDevice(DeviceIdentifier device, ReinitializedState state,
                                                   char[] password) {
        Objects.requireNonNull(state, "state");
        return passwordProtected(device, ServiceChoice.REINITIALIZE_DEVICE, password,
                pw -> DeviceManagementCodec.encodeReinitializeDevice(state.value(), pw));
    }

    CompletionStage<Void> timeSynchronization(DeviceIdentifier device, LocalDateTime localTime) {
        return unicastUnconfirmed(device, ServiceChoice.TIME_SYNCHRONIZATION, timeSyncParameters(localTime));
    }

    CompletionStage<Void> utcTimeSynchronization(DeviceIdentifier device, Instant time) {
        return unicastUnconfirmed(device, ServiceChoice.UTC_TIME_SYNCHRONIZATION, timeSyncParameters(utc(time)));
    }

    CompletionStage<Void> broadcastTimeSynchronization(LocalDateTime localTime) {
        return broadcastUnconfirmed(ServiceChoice.TIME_SYNCHRONIZATION, timeSyncParameters(localTime));
    }

    CompletionStage<Void> broadcastUtcTimeSynchronization(Instant time) {
        return broadcastUnconfirmed(ServiceChoice.UTC_TIME_SYNCHRONIZATION, timeSyncParameters(utc(time)));
    }

    private static LocalDateTime utc(Instant time) {
        return LocalDateTime.ofInstant(Objects.requireNonNull(time, "time"), ZoneOffset.UTC);
    }

    /** The Date and Time of a (UTC)TimeSynchronization; BACnet numbers weekdays 1 (Monday) to 7, as java.time. */
    static byte[] timeSyncParameters(LocalDateTime t) {
        Objects.requireNonNull(t, "time");
        if (t.getYear() < 1900 || t.getYear() > 2154) {
            throw new IllegalArgumentException("year must be 1900..2154");
        }
        return DeviceManagementCodec.encodeTimeSynchronization(
                new BACnetValue.Date(t.getYear(), t.getMonthValue(), t.getDayOfMonth(), t.getDayOfWeek().getValue()),
                new BACnetValue.Time(t.getHour(), t.getMinute(), t.getSecond(), t.getNano() / 10_000_000));
    }

    CompletionStage<Void> broadcastUnconfirmed(int service, byte[] params) {
        try {
            engine.broadcast(service, params);
            return CompletableFuture.completedFuture(null);
        } catch (BACnetException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    CompletionStage<Void> unicastUnconfirmed(DeviceIdentifier device, int service, byte[] params) {
        Objects.requireNonNull(device, "device");
        return engine.resolveInternal(device).copy().thenCompose(binding -> {
            BACnetException refused = engine.refusal();
            Link t = engine.link();
            if (refused != null || t == null) {
                return CompletableFuture.failedFuture(refused != null ? refused
                        : new BACnetClosedException("client not connected"));
            }
            byte[] datagram = Frames.unicast(binding.address(), false,
                    new Apdu.UnconfirmedRequest(service, params));
            try {
                t.send(datagram, binding.address());
                stats.datagramsSent.increment();
                return CompletableFuture.completedFuture(null);
            } catch (IOException e) {
                stats.networkErrors.increment();
                diagnostics.emit(Kind.NETWORK_ERROR, binding.address(), "send failed: "
                        + e.getClass().getSimpleName());
                return CompletableFuture.failedFuture(new BACnetTransportException("send failed", e));
            }
        });
    }

    /**
     * DCC or ReinitializeDevice: the caller's password is copied (its array stays the caller's to clear); the copy is
     * overwritten as soon as it was encoded or the request ended, and the encoded request once it is finished.
     */
    private CompletionStage<Void> passwordProtected(DeviceIdentifier device, int service, char[] password,
                                                    Function<Password, byte[]> encoder) {
        Objects.requireNonNull(device, "device");
        Password pw = password == null ? null : Password.copyOf(password);
        // engine.request() fails only through the returned future once the device is known to be non-null.
        CompletableFuture<Void> result = engine.request(device, service, binding -> {
            try {
                return encoder.apply(pw);
            } finally {
                if (pw != null) {
                    pw.clear();
                }
            }
        }, RequestEngine.simpleAck(null), true);
        if (pw != null) {
            result.whenComplete((v, e) -> pw.clear()); // the request may end before it was encoded
        }
        return result;
    }
}
