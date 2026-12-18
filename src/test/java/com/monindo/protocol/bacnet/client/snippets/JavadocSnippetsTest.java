package com.monindo.protocol.bacnet.client.snippets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.Blocking;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import com.monindo.protocol.bacnet.link.InMemoryNetwork;
import com.monindo.protocol.bacnet.node.BACnetNode;
import com.monindo.protocol.bacnet.type.Datatypes;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The code examples of the Javadoc. The Javadoc shows the regions between {@code @start} and {@code @end}. The tests
 * run the regions against a second client that has a Device identity, on a network in memory: it answers Who-Is and
 * the reads of its Device object, and refuses the other services. A method without {@code @Test} needs a real device
 * at a documentation address, so it only has to compile. DocsConsistencyTest checks that each example of the Javadoc
 * names a region of this class, and that an inline copy in module-info.java is the same as its region.
 */
class JavadocSnippetsTest {

    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(1001);

    private InMemoryNetwork network;
    private BACnetNode deviceNode;
    private BACnetNode clientNode;
    private BACnetClient device;
    private BACnetClient client;

    @BeforeEach
    void setUp() throws BACnetException {
        network = new InMemoryNetwork();
        deviceNode = BACnetNode.builder().dataLink(network.link(new byte[] {1}))
                .device(DEVICE.instance(), "Doc device").vendor(999, "Example vendor").build();
        clientNode = BACnetNode.builder().dataLink(network.link(new byte[] {2})).build();
        device = BACnetClient.builder().node(deviceNode).build();
        client = BACnetClient.builder().node(clientNode).build();
        device.connect();
        client.connect();
    }

    @AfterEach
    void tearDown() {
        client.close();
        device.close();
        clientNode.close();
        deviceNode.close();
        network.close();
    }

    static void quickStart() throws BACnetException, InterruptedException, UnknownHostException {
        // @start region=quick-start
        try (BACnetClient client = BACnetClient.builder()
                .bindAddress(InetAddress.getByName("192.0.2.20"))   // the interface on the BACnet network
                .build()) {
            client.connect();
            DeviceIdentifier device = DeviceIdentifier.of(1001);
            ObjectIdentifier sensor = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3);

            BACnetValue value = Blocking.await(
                    client.readProperty(device, sensor, PropertyIdentifier.PRESENT_VALUE), Duration.ofSeconds(10));
        }
        // @end
    }

    static void readProperty(BACnetClient client, DeviceIdentifier device, Consumer<String> show,
                             Consumer<Throwable> report) {
        // @start region=read-property
        client.readProperty(device, device.objectIdentifier(), PropertyIdentifier.OBJECT_NAME)
                .whenComplete((value, failure) -> {
                    if (failure != null) {
                        report.accept(failure);   // a dependent stage wraps it in a CompletionException
                    } else if (value instanceof BACnetValue.CharacterString name) {
                        show.accept(name.text());   // null if the library does not decode the character set
                    }
                });
        // @end
    }

    @Test
    void readsTheObjectName() throws Exception {
        CompletableFuture<String> name = new CompletableFuture<>();
        readProperty(client, DEVICE, name::complete, name::completeExceptionally);
        assertThat(name.get(10, TimeUnit.SECONDS)).isEqualTo("Doc device");
    }

    static long[] readTyped(BACnetClient client, DeviceIdentifier device) throws BACnetException,
            InterruptedException {
        // @start region=read-typed
        ObjectIdentifier deviceObject = device.objectIdentifier();
        Duration wait = Duration.ofSeconds(10);
        long maxApdu = Blocking.await(client.readProperty(device, deviceObject,
                PropertyReference.of(PropertyIdentifier.MAX_APDU_LENGTH_ACCEPTED), Datatypes.UNSIGNED), wait);
        Segmentation segmentation = Blocking.await(client.readProperty(device, deviceObject,
                PropertyReference.of(PropertyIdentifier.SEGMENTATION_SUPPORTED), Datatypes.SEGMENTATION), wait);
        // @end
        return new long[] {maxApdu, segmentation.ordinal()};
    }

    @Test
    void readsTypedValues() throws Exception {
        long[] values = readTyped(client, DEVICE);
        assertThat(values[0]).isEqualTo(1476);
        assertThat(Segmentation.values()[(int) values[1]]).isNotNull();
    }

    static void writeProperty(BACnetClient client, DeviceIdentifier device) throws BACnetException,
            InterruptedException {
        // @start region=write-property
        ObjectIdentifier setpoint = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
        PropertyReference value = PropertyReference.of(PropertyIdentifier.PRESENT_VALUE);
        Duration wait = Duration.ofSeconds(10);
        Blocking.await(client.writeProperty(device, setpoint, value, new BACnetValue.Real(21.5f), Priority.of(8)), wait);
        // Later: give the control back to the lower priorities.
        Blocking.await(client.relinquish(device, setpoint, PropertyIdentifier.PRESENT_VALUE, Priority.of(8)), wait);
        // @end
    }

    @Test
    void aRefusedWriteFailsWithABACnetException() {
        // The device of the test serves no Analog Value object: it refuses the write.
        assertThatThrownBy(() -> writeProperty(client, DEVICE)).isInstanceOf(BACnetException.class);
    }

    static void monitor(BACnetClient client, DeviceIdentifier device, ObjectIdentifier object,
                        PropertyReference property, Consumer<BACnetValue> show) {
        // @start region=monitor
        MonitorOptions options = MonitorOptions.defaults().pollInterval(Duration.ofSeconds(30));  // if COV is refused
        client.monitor(device, object, property, options).subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);   // the client buffers the updates: see ClientLimits
            }

            @Override
            public void onNext(ValueUpdate update) {
                update.value().ifPresent(show);   // else update.failure() tells why there is no value
            }

            @Override
            public void onError(Throwable failure) {
                // The client is closed, or does not know the device.
            }

            @Override
            public void onComplete() {
                // The client was closed.
            }
        });
        // @end
    }

    @Test
    void monitorsAValue() throws Exception {
        CompletableFuture<BACnetValue> first = new CompletableFuture<>();
        // The device of the test refuses COV: the client reads the value instead.
        monitor(client, DEVICE, DEVICE.objectIdentifier(), PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
                first::complete);
        assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(BACnetValue.CharacterString.of("Doc device"));
    }

    @Test
    void clientLimits() {
        // @start region=client-limits
        ClientLimits limits = ClientLimits.builder()
                .maxCovSubscriptions(5000)                // a large supervisor
                .notificationBufferSize(1024)
                .overflowPolicy(OverflowPolicy.FAIL)      // a slow subscriber fails, and loses no update unseen
                .build();
        // @end
        assertThat(limits.maxCovSubscriptions()).isEqualTo(5000);
        assertThat(limits.notificationBufferSize()).isEqualTo(1024);
        assertThat(limits.overflowPolicy()).isEqualTo(OverflowPolicy.FAIL);
        assertThat(limits.maxCovSubscriptionsPerDevice()).isEqualTo(ClientLimits.defaults()
                .maxCovSubscriptionsPerDevice());
    }
}
