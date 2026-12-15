package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.apdu.DeviceManagementCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetDeviceNotFoundException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.CommunicationState;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorClass;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ReinitializedState;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.Password;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Requirement;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * DeviceCommunicationControl and ReinitializeDevice sent by a real client to {@link FakeDevice} over UDP on
 * 127.0.0.1: what goes on the wire, how answers map to the stage, and how the password is handled (SEC-SECRET-001).
 */
@Timeout(30)
class ClientDeviceManagementTest {

    private static final int INSTANCE = 1002;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(INSTANCE);
    private static final String SECRET = "filister";

    private FakeDevice device;
    private BACnetClient client;
    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Apdu.ConfirmedRequest> requests = new LinkedBlockingQueue<>();

    @BeforeEach
    void setUp() throws Exception {
        device = new FakeDevice(INSTANCE);
        client = BACnetClient.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(300))
                .retries(1)
                .resolveTimeout(Duration.ofMillis(500))
                .diagnosticListener(events::add)
                .build();
        client.connect();
        client.registerDevice(DEVICE, device.address(), 1476);
        // Acknowledges every DCC and ReinitializeDevice carrying the right password or none.
        device.handler = (d, from, req) -> {
            requests.add(req);
            if (req.serviceChoice() != ServiceChoice.DEVICE_COMMUNICATION_CONTROL
                    && req.serviceChoice() != ServiceChoice.REINITIALIZE_DEVICE) {
                return false;
            }
            boolean wrong = req.serviceChoice() == ServiceChoice.DEVICE_COMMUNICATION_CONTROL
                    ? wrongPassword(DeviceManagementCodec.decodeDeviceCommunicationControl(req.parameters(),
                    DecodeLimits.DEFAULT))
                    : wrongPassword(DeviceManagementCodec.decodeReinitializeDevice(req.parameters(), DecodeLimits.DEFAULT));
            if (wrong) {
                d.error(from, req, ErrorClass.SECURITY.value(), ErrorCode.PASSWORD_FAILURE.value());
            } else {
                d.simpleAck(from, req);
            }
            return true;
        };
    }

    private static boolean wrongPassword(DeviceManagementCodec.DeviceCommunicationControl r) {
        return r.hasPassword() && !r.passwordMatches(Password.copyOf(SECRET.toCharArray()));
    }

    private static boolean wrongPassword(DeviceManagementCodec.ReinitializeDevice r) {
        return r.hasPassword() && !r.passwordMatches(Password.copyOf(SECRET.toCharArray()));
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        assertThat(device.handlerFailures).as("fake device handler failures").isEmpty();
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        try {
            return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (Exception) e.getCause();
        }
    }

    private Apdu.ConfirmedRequest lastRequest() throws InterruptedException {
        Apdu.ConfirmedRequest r = requests.poll(5, TimeUnit.SECONDS);
        assertThat(r).isNotNull();
        return r;
    }

    @Test
    @Requirement("SEC-SECRET-001")
    void communicationControlCarriesStateDurationAndPassword() throws Exception {
        char[] password = SECRET.toCharArray();
        await(client.deviceCommunicationControl(DEVICE, CommunicationState.INITIATION_DISABLED,
                Duration.ofMinutes(5), password));
        assertThat(password).as("the caller's array is left alone").containsExactly(SECRET.toCharArray());

        DeviceManagementCodec.DeviceCommunicationControl sent = DeviceManagementCodec.decodeDeviceCommunicationControl(
                lastRequest().parameters(), DecodeLimits.DEFAULT);
        assertThat(sent.enableDisable()).isEqualTo(CommunicationState.INITIATION_DISABLED.value());
        assertThat(sent.minutes()).isEqualTo(5);
        assertThat(sent.passwordMatches(Password.copyOf(SECRET.toCharArray()))).isTrue();

        await(client.deviceCommunicationControl(DEVICE, CommunicationState.ENABLED));
        DeviceManagementCodec.DeviceCommunicationControl enable = DeviceManagementCodec.decodeDeviceCommunicationControl(
                lastRequest().parameters(), DecodeLimits.DEFAULT);
        assertThat(enable.enableDisable()).isZero();
        assertThat(enable.minutes()).isEqualTo(-1);
        assertThat(enable.hasPassword()).isFalse();
    }

    @Test
    @Requirement("SEC-SECRET-001")
    void reinitializeCarriesStateAndPassword() throws Exception {
        await(client.reinitializeDevice(DEVICE, ReinitializedState.WARMSTART, SECRET.toCharArray()));
        DeviceManagementCodec.ReinitializeDevice sent = DeviceManagementCodec.decodeReinitializeDevice(lastRequest().parameters(),
                DecodeLimits.DEFAULT);
        assertThat(sent.state()).isEqualTo(ReinitializedState.WARMSTART.value());
        assertThat(sent.passwordMatches(Password.copyOf(SECRET.toCharArray()))).isTrue();

        await(client.reinitializeDevice(DEVICE, ReinitializedState.ACTIVATE_CHANGES, null));
        DeviceManagementCodec.ReinitializeDevice bare = DeviceManagementCodec.decodeReinitializeDevice(lastRequest().parameters(),
                DecodeLimits.DEFAULT);
        assertThat(bare.state()).isEqualTo(7);
        assertThat(bare.hasPassword()).isFalse();
    }

    @Test
    @Requirement("SEC-SECRET-001")
    void aWrongPasswordFailsTheStageWithoutShowingThePassword() {
        String wrong = "not-" + SECRET;
        assertThatThrownBy(() -> await(client.reinitializeDevice(DEVICE, ReinitializedState.COLDSTART,
                wrong.toCharArray())))
                .isInstanceOfSatisfying(BACnetErrorException.class, e -> {
                    assertThat(e.error().errorClass()).isEqualTo(ErrorClass.SECURITY);
                    assertThat(e.error().errorCode()).isEqualTo(ErrorCode.PASSWORD_FAILURE);
                    assertThat(e.getMessage()).doesNotContain(wrong).doesNotContain(SECRET);
                });
        assertThatThrownBy(() -> await(client.deviceCommunicationControl(DEVICE, CommunicationState.DISABLED, null,
                wrong.toCharArray())))
                .isInstanceOf(BACnetErrorException.class);
        assertThat(events).allSatisfy(e -> assertThat(e.toString()).doesNotContain(wrong).doesNotContain(SECRET));
    }

    @Test
    @Requirement("SEC-SECRET-001")
    void anUnansweredRequestEndsAndShowsNoPassword() throws Exception {
        device.handler = (d, from, req) -> true; // never answers
        char[] password = SECRET.toCharArray();
        assertThatThrownBy(() -> await(client.deviceCommunicationControl(DEVICE, CommunicationState.DISABLED,
                Duration.ofMinutes(1), password)))
                .isInstanceOf(BACnetTimeoutException.class)
                .satisfies(e -> assertThat(String.valueOf(e)).doesNotContain(SECRET));
        assertThat(password).containsExactly(SECRET.toCharArray());
        assertThat(events).allSatisfy(e -> assertThat(e.toString()).doesNotContain(SECRET));
    }

    @Test
    @Requirement("SEC-SECRET-001")
    void argumentsAreCheckedBeforeAnythingIsSent() {
        char[] tooLong = "123456789012345678901".toCharArray();
        assertThatThrownBy(() -> client.reinitializeDevice(DEVICE, ReinitializedState.COLDSTART, tooLong))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("1234567890"));
        assertThat(tooLong).as("the caller's array is left alone").containsExactly(
                "123456789012345678901".toCharArray());
        assertThatThrownBy(() -> client.reinitializeDevice(DEVICE, ReinitializedState.COLDSTART, new char[0]))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.reinitializeDevice(DEVICE, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.reinitializeDevice(null, ReinitializedState.COLDSTART, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.deviceCommunicationControl(DEVICE, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.deviceCommunicationControl(null, CommunicationState.ENABLED))
                .isInstanceOf(NullPointerException.class);
        for (Duration bad : List.of(Duration.ZERO, Duration.ofMinutes(-1), Duration.ofSeconds(90),
                Duration.ofMinutes(65_536), Duration.ofMinutes(1).plusNanos(1))) {
            assertThatThrownBy(() -> client.deviceCommunicationControl(DEVICE, CommunicationState.DISABLED, bad, null))
                    .as(bad.toString()).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> client.deviceCommunicationControl(DEVICE, CommunicationState.ENABLED,
                Duration.ofMinutes(1), null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(requests).isEmpty();
    }

    @Test
    void theLongestDurationAndPasswordAreAccepted() throws Exception {
        char[] longest = "ABCDEFGHIJKLMNOPQRST".toCharArray();
        device.handler = (d, from, req) -> {
            requests.add(req);
            d.simpleAck(from, req);
            return true;
        };
        await(client.deviceCommunicationControl(DEVICE, CommunicationState.DISABLED, Duration.ofMinutes(65_535),
                longest));
        DeviceManagementCodec.DeviceCommunicationControl sent = DeviceManagementCodec.decodeDeviceCommunicationControl(
                lastRequest().parameters(), DecodeLimits.DEFAULT);
        assertThat(sent.minutes()).isEqualTo(65_535);
        assertThat(sent.passwordMatches(Password.copyOf(longest))).isTrue();
    }

    // ---- time synchronisation -----------------------------------------------------------------------------------

    /** The next unconfirmed request of the given service the device received. */
    private DeviceManagementCodec.TimeSync nextTimeSync(int service) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < end) {
            FakeDevice.Received r = device.received.poll(100, TimeUnit.MILLISECONDS);
            if (r != null && r.apdu() instanceof Apdu.UnconfirmedRequest u && u.serviceChoice() == service) {
                return DeviceManagementCodec.decodeTimeSynchronization(u.parameters(), DecodeLimits.DEFAULT);
            }
        }
        throw new AssertionError("no time synchronisation received");
    }

    @Test
    @Requirement("REQ-TS-001")
    void timeSynchronizationCarriesTheDateAndTime() throws Exception {
        // 2026-12-04 is a Friday: BACnet day of week 5.
        await(client.timeSynchronization(DEVICE, LocalDateTime.of(2026, 12, 4, 13, 45, 7, 129_000_000)));
        DeviceManagementCodec.TimeSync local = nextTimeSync(ServiceChoice.TIME_SYNCHRONIZATION);
        assertThat(local.date()).isEqualTo(new BACnetValue.Date(2026, 12, 4, 5));
        assertThat(local.time()).isEqualTo(new BACnetValue.Time(13, 45, 7, 12));

        // 23:30 at UTC+1 is 22:30 UTC, the same day; a Sunday maps to 7.
        await(client.utcTimeSynchronization(DEVICE, OffsetDateTime.of(2026, 12, 6, 23, 30, 0, 0,
                ZoneOffset.ofHours(1)).toInstant()));
        DeviceManagementCodec.TimeSync utc = nextTimeSync(ServiceChoice.UTC_TIME_SYNCHRONIZATION);
        assertThat(utc.date()).isEqualTo(new BACnetValue.Date(2026, 12, 6, 7));
        assertThat(utc.time()).isEqualTo(new BACnetValue.Time(22, 30, 0, 0));

        await(client.broadcastTimeSynchronization(LocalDateTime.of(1900, 1, 1, 0, 0)));
        assertThat(nextTimeSync(ServiceChoice.TIME_SYNCHRONIZATION).date()).isEqualTo(new BACnetValue.Date(1900, 1, 1,
                1));
        await(client.broadcastUtcTimeSynchronization(LocalDateTime.of(2154, 12, 31, 23, 59, 59, 999_999_999)
                .toInstant(ZoneOffset.UTC)));
        DeviceManagementCodec.TimeSync last = nextTimeSync(ServiceChoice.UTC_TIME_SYNCHRONIZATION);
        assertThat(last.date()).isEqualTo(new BACnetValue.Date(2154, 12, 31, 2));
        assertThat(last.time()).isEqualTo(new BACnetValue.Time(23, 59, 59, 99));
        assertThat(requests).as("no confirmed request").isEmpty();
    }

    @Test
    @Requirement("REQ-TS-001")
    void timeSynchronizationArgumentsAreChecked() throws Exception {
        assertThatThrownBy(() -> client.timeSynchronization(DEVICE, LocalDateTime.of(1899, 12, 31, 23, 59)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.broadcastTimeSynchronization(LocalDateTime.of(2155, 1, 1, 0, 0)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.utcTimeSynchronization(DEVICE, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.broadcastUtcTimeSynchronization(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> client.timeSynchronization(null, LocalDateTime.of(2026, 1, 1, 0, 0)))
                .isInstanceOf(NullPointerException.class);

        // An unknown device that never answers Who-Is fails the stage; a closed client cannot send.
        device.answerWhoIs = false;
        assertThatThrownBy(() -> await(client.timeSynchronization(DeviceIdentifier.of(4_000_000),
                LocalDateTime.of(2026, 1, 1, 0, 0)))).isInstanceOf(BACnetDeviceNotFoundException.class);
        client.close();
        assertThatThrownBy(() -> await(client.broadcastTimeSynchronization(LocalDateTime.of(2026, 1, 1, 0, 0))))
                .isInstanceOf(BACnetClosedException.class);
        assertThatThrownBy(() -> await(client.utcTimeSynchronization(DEVICE, Instant.EPOCH.plusSeconds(4_000_000_000L))))
                .isInstanceOf(BACnetClosedException.class);
    }
}
