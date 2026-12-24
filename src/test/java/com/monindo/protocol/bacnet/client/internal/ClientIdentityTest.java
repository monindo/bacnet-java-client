package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ApduCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.codec.ByteReader;
import com.monindo.protocol.bacnet.codec.DecodeLimits;
import com.monindo.protocol.bacnet.network.Npdu;
import com.monindo.protocol.bacnet.network.NpduCodec;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.support.AnomalyReports;
import com.monindo.protocol.bacnet.transport.Bvlc;
import com.monindo.protocol.bacnet.transport.BvlcCodec;
import com.monindo.protocol.bacnet.tsm.Frames;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** A client with a Device identity of its own, without a server. */
class ClientIdentityTest {

    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private static BACnetClient.Builder loopback() {
        return BACnetClient.builder().bindAddress(LOOPBACK).port(0).broadcastAddress(LOOPBACK);
    }

    private static Apdu readName(BACnetClient client, int instance) throws Exception {
        return read(client, instance, PropertyIdentifier.OBJECT_NAME);
    }

    /** Sends a ReadProperty of the client's Device object and returns what comes back. */
    private static Apdu read(BACnetClient client, int instance, PropertyIdentifier property) throws Exception {
        InetSocketAddress target = ((DefaultBACnetClient) client).localAddress();
        try (DatagramSocket peer = new DatagramSocket(0, LOOPBACK)) {
            peer.setSoTimeout(5_000);
            byte[] request = Frames.unicast(BACnetAddress.ip(target), true, new Apdu.ConfirmedRequest(false, false,
                    false, 0, 5, 1, 0, 0, ServiceChoice.READ_PROPERTY, PropertyCodec.encodeReadProperty(
                            ObjectIdentifier.of(ObjectType.DEVICE, instance),
                            PropertyReference.of(property), 64)));
            peer.send(new DatagramPacket(request, request.length, target));
            DatagramPacket answer = new DatagramPacket(new byte[1600], 1600);
            peer.receive(answer);
            byte[] data = Arrays.copyOf(answer.getData(), answer.getLength());
            Bvlc bvlc = BvlcCodec.decode(data, data.length);
            Npdu npdu = NpduCodec.decode(new ByteReader(data, bvlc.npduOffset(), bvlc.npduLength()));
            return ApduCodec.decode(new ByteReader(data, npdu.payloadOffset(), npdu.payloadLength()));
        }
    }

    @Test
    void aClientWithAnIdentityIsReadable() throws Exception {
        try (BACnetClient client = loopback().device(321, "operator workstation").vendor(999, "tests").build()) {
            client.connect();
            assertThat(readName(client, 321)).isInstanceOf(Apdu.ComplexAck.class);
            Apdu.ComplexAck firmware =
                    (Apdu.ComplexAck) read(client, 321, PropertyIdentifier.FIRMWARE_REVISION);
            assertThat(PropertyCodec.decodeReadPropertyAck(firmware.parameters(), DecodeLimits.DEFAULT).values())
                    .containsExactly(BACnetValue.CharacterString.of(AnomalyReports.version(BACnetClient.class)));
        }
    }

    @Test
    void aClientWithoutAnIdentityServesNothing() throws Exception {
        try (BACnetClient client = loopback().build()) {
            client.connect();
            assertThat(readName(client, 321)).isInstanceOf(Apdu.Reject.class);
        }
    }

    @Test
    void theIdentityIsChecked() {
        assertThatThrownBy(() -> loopback().device(1, "x").build()).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> loopback().device(4_194_303, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> loopback().device(1, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> loopback().vendor(-1, "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> loopback().vendor(1, "x".repeat(256))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aClientOnANodeDisconnectsAndReconnects() throws Exception {
        try (BACnetNode node = BACnetNode.builder().bindAddress(LOOPBACK).port(0).device(321, "workstation")
                .vendor(999, "tests").build()) {
            BACnetClient client = BACnetClient.builder().node(node).build();
            client.connect();
            assertThat(readName(client, 321)).isInstanceOf(Apdu.ComplexAck.class);
            client.disconnect();
            assertThat(node.isRunning()).isTrue();
            client.connect();
            assertThat(client.isConnected()).isTrue();
            client.close();
            assertThat(node.isRunning()).isTrue();
        }
    }
}
