package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetTransportException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.node.internal.DefaultBACnetNode;
import com.monindo.protocol.bacnet.transport.Link;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** An unchecked exception below or inside a request ends the request: no future stays pending, no slot is lost. */
class UncheckedFailureTest {

    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

    private BACnetNode node;
    private BACnetClient client;

    @BeforeEach
    void setUp() throws Exception {
        node = BACnetNode.builder().bindAddress(java.net.InetAddress.getLoopbackAddress()).port(0).build();
        ((DefaultBACnetNode) node).linkOpener(n -> new Link() {
            @Override
            public void send(byte[] datagram, BACnetAddress destination) {
                throw new IllegalStateException("broken link");
            }

            @Override
            public void broadcast(byte[] datagram) {
                throw new IllegalStateException("broken link");
            }

            @Override
            public void close() {
            }
        });
        client = BACnetClient.builder().node(node)
                .limits(ClientLimits.builder().maxConcurrentDiscoveries(1).build()).build();
        client.connect();
    }

    @AfterEach
    void close() {
        client.close();
        node.close();
    }

    private static void fails(CompletionStage<?> stage, Class<? extends Throwable> cause) {
        assertThatThrownBy(() -> stage.toCompletableFuture().get(5, TimeUnit.SECONDS)).cause().isInstanceOf(cause);
    }

    @Test
    void aRequestToADeviceThatCannotBeLocatedFailsEachTime() {
        for (int i = 0; i < 2; i++) {
            fails(client.readProperty(DeviceIdentifier.of(7), AV1, PropertyIdentifier.PRESENT_VALUE),
                    BACnetTransportException.class);
        }
    }

    @Test
    void aDiscoveryThatCannotBeSentGivesItsSlotBack() {
        for (int i = 0; i < 2; i++) {
            fails(client.discover(Duration.ofMillis(50)), BACnetTransportException.class);
        }
    }

    @Test
    void anEncoderThatThrowsFailsTheRequest() throws Exception {
        client.registerDevice(DeviceIdentifier.of(8), BACnetAddress.ip(
                java.net.InetAddress.getLoopbackAddress(), 47809), 1476);
        Field f = DefaultBACnetClient.class.getDeclaredField("engine");
        f.setAccessible(true);
        RequestEngine engine = (RequestEngine) f.get(client);
        fails(engine.request(DeviceIdentifier.of(8), 12, d -> {
            throw new IllegalStateException("encoder defect");
        }, RequestEngine.simpleAck(null)), IllegalStateException.class);
        assertThat(engine.isConnected()).isTrue();
    }
}
