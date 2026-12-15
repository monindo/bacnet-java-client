package com.monindo.protocol.bacnet.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import java.net.InetAddress;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Validation of the client API types (limits, COV options, builder). */
class ClientApiValidationTest {

    @Test
    void covOptions() {
        CovOptions o = CovOptions.defaults();
        assertThat(o.isConfirmed()).isFalse();
        assertThat(o.lifetime()).isEqualTo(CovOptions.DEFAULT_LIFETIME);
        assertThat(o.property()).isEmpty();
        CovOptions p = o.confirmed(true).lifetime(Duration.ofMinutes(1))
                .property(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE)).covIncrement(0.5f);
        assertThat(p.isConfirmed()).isTrue();
        assertThat(p.covIncrement()).contains(0.5f);
        assertThatThrownBy(() -> o.lifetime(Duration.ofSeconds(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> o.lifetime(Duration.ofDays(2))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> o.covIncrement(1f)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> o.property(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE))
                .covIncrement(-1f)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void limitsValidateTheirArguments() {
        ClientLimits l = ClientLimits.builder().maxApduLengthAccepted(480).maxSegmentsAccepted(8).windowSize(4)
                .maxInFlightPerDevice(2).maxQueuedPerDevice(3).maxInFlightTotal(10).maxQueuedTotal(7)
                .maxNestingDepth(8)
                .maxDecodedValues(100).maxDeviceCacheEntries(10).maxIAmPerSecond(5).maxCovSubscriptions(5)
                .maxCovSubscriptionsPerDevice(2).notificationBufferSize(4).overflowPolicy(OverflowPolicy.FAIL)
                .maxConcurrentDiscoveries(2).maxPendingResolutions(2).maxPublisherSubscribers(2).breakerThreshold(0)
                .breakerOpenDuration(Duration.ofSeconds(1)).maxDiagnosticEventsPerSecond(1).build();
        assertThat(l.maxQueuedTotal()).isEqualTo(7);
        assertThat(ClientLimits.defaults().maxQueuedTotal()).isEqualTo(4096);
        assertThat(l.maxReassemblyLength()).isEqualTo(480 * 8);
        assertThat(l.overflowPolicy()).isEqualTo(OverflowPolicy.FAIL);
        assertThat(l.breakerThreshold()).isZero();
        ClientLimits.Builder b = ClientLimits.builder();
        assertThatThrownBy(() -> b.maxApduLengthAccepted(100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.maxSegmentsAccepted(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.windowSize(128)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.maxInFlightPerDevice(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.maxQueuedTotal(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.maxNestingDepth(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.breakerOpenDuration(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.overflowPolicy(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void builderValidatesItsArguments() throws Exception {
        BACnetClient.Builder b = BACnetClient.builder();
        assertThatThrownBy(() -> b.port(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.broadcastPort(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.apduTimeout(Duration.ofMillis(10))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.retries(11)).isInstanceOf(IllegalArgumentException.class);
        InetAddress six = InetAddress.getByName("::1");
        assertThatThrownBy(() -> BACnetClient.builder().bindAddress(six).broadcastPort(47808).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetClient.builder().bindAddress(InetAddress.getByName("::")).build())
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> BACnetClient.builder().bindAllInterfaces()
                .multicastGroup(InetAddress.getByName("ff02::bac0")).build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> b.multicastGroup(six)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> b.broadcastAddress(InetAddress.getByName("::1")))
                .isInstanceOf(IllegalArgumentException.class);
        try (BACnetClient c = BACnetClient.builder().bindAllInterfaces().port(0).build()) {
            assertThat(c.getState()).isEqualTo(ClientState.NEW);
            assertThat(c.isConnected()).isFalse();
            assertThat(c.statistics().requests()).isZero();
        }
    }
}
