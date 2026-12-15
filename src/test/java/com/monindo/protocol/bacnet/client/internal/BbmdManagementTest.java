package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BroadcastDistributionEntry;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.BbmdSettings;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The client's BBMD calls, against a BBMD node on the loopback. */
class BbmdManagementTest {

    @Test
    void readsTheTablesAndReportsARefusal() throws Exception {
        int port;
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            port = s.getLocalPort();
        }
        InetSocketAddress at = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
        BroadcastDistributionEntry own = BroadcastDistributionEntry.unicast(at);
        try (BACnetNode bbmd = BACnetNode.builder().bindAddress(InetAddress.getLoopbackAddress()).port(port)
                .broadcastAddress(InetAddress.getLoopbackAddress()).bbmd(BbmdSettings.builder().entry(own).build())
                .build();
                BACnetClient client = BACnetClient.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                        .build()) {
            bbmd.start();
            assertThatThrownBy(() -> client.readForeignDeviceTable(at).toCompletableFuture().get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(BACnetClosedException.class);
            client.connect();
            assertThat(client.readBroadcastDistributionTable(at).toCompletableFuture().get(5, TimeUnit.SECONDS))
                    .containsExactly(own);
            assertThat(client.readForeignDeviceTable(at).toCompletableFuture().get(5, TimeUnit.SECONDS)).isEmpty();
            assertThatThrownBy(() -> client.writeBroadcastDistributionTable(at, List.of(own)).toCompletableFuture()
                    .get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(BACnetProtocolException.class);
            assertThatThrownBy(() -> client.deleteForeignDeviceEntry(at, at).toCompletableFuture()
                    .get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(BACnetProtocolException.class);
        }
    }
}
