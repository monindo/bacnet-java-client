package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.NetworkNumber;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.RouterAnnouncement;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.DiscoveryCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.codec.ByteWriter;
import com.monindo.protocol.bacnet.kb.Requirement;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Router, network-number and one-network discovery, against a socket that plays the network. */
class NetworkDiscoveryTest {

    private static final Duration WINDOW = Duration.ofMillis(500);

    private DatagramSocket network;
    private BACnetNode node;
    private BACnetClient client;
    private SocketAddress clientAt;

    @BeforeEach
    void connect() throws Exception {
        network = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        network.setSoTimeout(3000);
        node = BACnetNode.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress()).broadcastPort(network.getLocalPort()).build();
        client = BACnetClient.builder().node(node).build();
        client.connect();
    }

    @AfterEach
    void close() {
        client.close();
        node.close();
        network.close();
    }

    /** The next datagram of the client, in hex; remembers where to answer. */
    private String asked() throws IOException {
        DatagramPacket p = new DatagramPacket(new byte[1500], 1500);
        network.receive(p);
        clientAt = p.getSocketAddress();
        return HexFormat.of().formatHex(Arrays.copyOf(p.getData(), p.getLength()));
    }

    private void answer(int function, byte[] npdu) throws IOException {
        byte[] datagram = BvlcCodec.wrap(function, npdu);
        network.send(new DatagramPacket(datagram, datagram.length, clientAt));
    }

    private void answer(int function, String npdu) throws IOException {
        answer(function, HexFormat.of().parseHex(npdu));
    }

    private static <T> T get(CompletionStage<T> stage) throws Exception {
        CompletableFuture<T> future = stage.toCompletableFuture();
        return future.get(5, TimeUnit.SECONDS);
    }

    @Test
    @Requirement("REQ-NET-012")
    void gathersTheRoutersAndTheirNetworks() throws Exception {
        CompletionStage<List<RouterAnnouncement>> found = client.discoverRouters(WINDOW);
        assertThat(asked()).isEqualTo("810b0007018000");
        answer(Bvlc.ORIGINAL_BROADCAST_NPDU, "01800100c8012c");
        answer(Bvlc.ORIGINAL_BROADCAST_NPDU, "01800100c80190");
        assertThat(get(found)).singleElement().satisfies(r -> {
            assertThat(r.router().socketAddress().getPort()).isEqualTo(network.getLocalPort());
            assertThat(r.networks()).containsExactly(200, 300, 400);
        });
    }

    @Test
    @Requirement("REQ-NET-012")
    void boundsTheNetworksOfOneRouter() throws Exception {
        CompletionStage<List<RouterAnnouncement>> found = client.discoverRouters(WINDOW);
        asked();
        for (int first : new int[] {1, 701}) {
            ByteWriter w = new ByteWriter(1500);
            w.u8(1).u8(0x80).u8(1);
            IntStream.range(first, first + 700).forEach(w::u16);
            answer(Bvlc.ORIGINAL_BROADCAST_NPDU, w.toByteArray());
        }
        assertThat(get(found).getFirst().networks()).hasSize(DiscoveryServices.MAX_NETWORKS_PER_ROUTER);
    }

    @Test
    void prefersTheNumberFromAConfiguredSource() throws Exception {
        CompletionStage<java.util.Optional<NetworkNumber>> found = client.discoverNetworkNumber(WINDOW);
        assertThat(asked()).isEqualTo("810b0007018012");
        answer(Bvlc.ORIGINAL_BROADCAST_NPDU, "018013000700");
        answer(Bvlc.ORIGINAL_BROADCAST_NPDU, "018013000801");
        answer(Bvlc.ORIGINAL_BROADCAST_NPDU, "018013000900");
        assertThat(get(found)).contains(new NetworkNumber(8, true));
        assertThat(node.networkNumber()).contains(new NetworkNumber(8, true));
    }

    @Test
    void findsNoNumberWhenNobodyAnswers() throws Exception {
        assertThat(get(client.discoverNetworkNumber(Duration.ofMillis(50)))).isEmpty();
    }

    @Test
    void asksOneNetworkAndKeepsItsDevicesOnly() throws Exception {
        CompletionStage<List<DiscoveredDevice>> found = client.discoverNetwork(200, WINDOW);
        assertThat(asked()).isEqualTo("810b000c012000c800ff1008");
        for (int net : new int[] {200, 300}) {
            ByteWriter w = new ByteWriter(64);
            w.u8(1).u8(0x08).u16(net).u8(1).u8(0x2a);
            ApduCodec.encode(w, new Apdu.UnconfirmedRequest(ServiceChoice.I_AM, DiscoveryCodec.encodeIAm(
                    ObjectIdentifier.of(ObjectType.DEVICE, net), 1476, 3, 999)));
            answer(Bvlc.ORIGINAL_UNICAST_NPDU, w.toByteArray());
        }
        assertThat(get(found)).singleElement().satisfies(d -> {
            assertThat(d.device().instance()).isEqualTo(200);
            assertThat(d.address()).isEqualTo(BACnetAddress.remote(
                    (java.net.InetSocketAddress) network.getLocalSocketAddress(), 200, new byte[] {0x2a}));
        });
        assertThatThrownBy(() -> client.discoverNetwork(0xFFFF, WINDOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
