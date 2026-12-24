package com.monindo.protocol.bacnet.client.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.Blocking;
import com.monindo.protocol.bacnet.client.MonitorOptions;
import com.monindo.protocol.bacnet.client.ValueUpdate;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.kb.Kb;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Flow;
import org.junit.jupiter.api.Test;

/**
 * The examples of README.md and docs/reference/api-overview.md, kept here so that the compiler checks them. The methods are never
 * run (they need a real network); the test only checks that each example's key line is still in its document.
 */
class DocExamplesTest {

    @SuppressWarnings("unused")
    static void readmeExample() throws Exception {
        try (BACnetClient client = BACnetClient.builder()
                .bindAddress(InetAddress.getByName("192.168.10.5"))   // no default: choose the interface
                .build()) {
            client.connect();
            List<DiscoveredDevice> devices = client.discover(Duration.ofSeconds(2)).toCompletableFuture().join();
            DeviceIdentifier device = DeviceIdentifier.of(1001);
            ObjectIdentifier av1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
            BACnetValue value = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE)
                    .toCompletableFuture().join();
            client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                    new BACnetValue.Real(21.5f), Priority.of(12)).toCompletableFuture().join();
        }
    }

    @SuppressWarnings("unused")
    static void apiExamples() throws Exception {
        BACnetClient client = BACnetClient.builder()
                .bindAddress(InetAddress.getByName("192.168.10.5"))
                .build();
        client.connect();
        client.disconnect();
        client.connect();

        DeviceIdentifier device = DeviceIdentifier.of(1001);
        ObjectIdentifier av1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);

        BACnetValue pv = client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE).toCompletableFuture().join();

        List<PropertyResult> results = client.readPropertyMultiple(device, List.of(
                ReadAccessSpecification.of(av1, PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.OBJECT_NAME)))
                .toCompletableFuture().join();

        client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                new BACnetValue.Real(21.5f), Priority.of(12)).toCompletableFuture().join();
        client.relinquish(device, av1, PropertyIdentifier.PRESENT_VALUE, Priority.of(12)).toCompletableFuture().join();

        Flow.Publisher<CovNotification> publisher = client.subscribeCov(device, av1,
                CovOptions.defaults().confirmed(true).lifetime(Duration.ofMinutes(10)));
        publisher.subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            public void onNext(CovNotification n) {
                System.out.println(n.values());
            }

            public void onError(Throwable t) {
            }

            public void onComplete() {
            }
        });
        client.close();
    }

    /** Stands for the application's secret store in the example. */
    interface Vault {
        char[] devicePassword(DeviceIdentifier device);
    }

    @SuppressWarnings("unused")
    static void deviceManagementExample(BACnetClient client, DeviceIdentifier device, Vault vault) {
        char[] password = vault.devicePassword(device);              // 1..20 characters; clear text on the wire
        try {
            client.deviceCommunicationControl(device, com.monindo.protocol.bacnet.CommunicationState.INITIATION_DISABLED,
                    Duration.ofMinutes(30), password).toCompletableFuture().join();
            client.reinitializeDevice(device, com.monindo.protocol.bacnet.ReinitializedState.WARMSTART, password)
                    .toCompletableFuture().join();
        } finally {
            java.util.Arrays.fill(password, '\0');                     // the library copied it: the array is yours
        }
    }

    @SuppressWarnings("unused")
    static void alarmExample(BACnetClient client, DeviceIdentifier device) {
        com.monindo.protocol.bacnet.EventInformation page = client.getEventInformation(device)
                .toCompletableFuture().join();
        for (com.monindo.protocol.bacnet.EventSummary s : page.summaries()) {
            if (!s.acknowledgedTransitions().toOffnormal()
                    && !com.monindo.protocol.bacnet.EventState.NORMAL.equals(s.eventState())) {
                client.acknowledgeAlarm(device, 1, s.object(), s.eventState(), s.eventTimeStamps().get(0),
                        "operator", new com.monindo.protocol.bacnet.TimeStamp.OfSequenceNumber(0))
                        .toCompletableFuture().join();
            }
        }
    }

    @SuppressWarnings("unused")
    static void helperExamples(BACnetClient client, DeviceIdentifier device, ObjectIdentifier av1,
                               Flow.Subscriber<ValueUpdate> subscriber) throws Exception {
        BACnetValue value = Blocking.await(client.readProperty(device, av1, PropertyIdentifier.PRESENT_VALUE),
                Duration.ofSeconds(15));
        try {
            Blocking.await(client.writeProperty(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                    new BACnetValue.Real(21.5f), Priority.of(12)), Duration.ofSeconds(15));
        } catch (BACnetTimeoutException e) {
            // no answer
        } catch (BACnetException e) {
            // refused
        }
        List<ObjectIdentifier> objects = Blocking.await(client.readObjectList(device), Duration.ofSeconds(60));
        List<PropertyResult> names = Blocking.await(client.readBatch(device, objects.stream()
                .map(o -> ReadAccessSpecification.of(o, PropertyIdentifier.OBJECT_NAME))
                .toList()), Duration.ofSeconds(60));
        for (PropertyResult r : names) {
            r.value().ifPresent(v -> System.out.println(r.object() + " " + r.reference() + " = " + v));
            r.error().ifPresent(e -> System.out.println(r.object() + " " + r.reference() + " failed: " + e));
        }
        MonitorOptions options = MonitorOptions.defaults()
                .pollInterval(Duration.ofSeconds(30))
                .cov(CovOptions.defaults().confirmed(true).lifetime(Duration.ofMinutes(10)));
        CovOptions cov = CovOptions.defaults()
                .property(PropertyReference.of(PropertyIdentifier.PRESENT_VALUE))
                .covIncrement(0.5f);
        client.monitor(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE), options.cov(cov))
                .subscribe(subscriber);
        client.monitor(device, av1, PropertyReference.of(PropertyIdentifier.PRESENT_VALUE),
                MonitorOptions.defaults().pollOnly()).subscribe(subscriber);
    }

    @Test
    void examplesAreStillInTheDocuments() throws Exception {
        String readme = Files.readString(Kb.basedir().resolve("README.md"), StandardCharsets.UTF_8);
        String api = Files.readString(Kb.basedir().resolve("docs/reference/api-overview.md"), StandardCharsets.UTF_8);
        assertThat(Files.readString(Kb.basedir().resolve("docs/how-to/monitor-a-property.md")))
                .contains("MonitorOptions.defaults().pollOnly()");
        assertThat(Files.readString(Kb.basedir().resolve("docs/how-to/list-objects.md")))
                .contains("Blocking.await(client.readObjectList(device), Duration.ofSeconds(60))");
        assertThat(readme).contains("new BACnetValue.Real(21.5f), Priority.of(12)).toCompletableFuture().join();");
        assertThat(api).contains("client.relinquish(device, av1, PropertyIdentifier.PRESENT_VALUE, Priority.of(12))")
                .contains("CovOptions.defaults().confirmed(true).lifetime(Duration.ofMinutes(10))")
                .contains("ReadAccessSpecification.of(av1, PropertyIdentifier.PRESENT_VALUE, PropertyIdentifier.OBJECT_NAME)")
                .contains("client.reinitializeDevice(device, ReinitializedState.WARMSTART, password).toCompletableFuture().join();")
                .contains("java.util.Arrays.fill(password, '\\0');")
                .contains("if (!s.acknowledgedTransitions().toOffnormal() && !EventState.NORMAL.equals(s.eventState())) {")
                .contains("\"operator\", new TimeStamp.OfSequenceNumber(0)).toCompletableFuture().join();");
    }
}
