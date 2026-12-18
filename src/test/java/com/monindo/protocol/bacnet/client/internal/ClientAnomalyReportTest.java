package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetTimeoutException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.anomaly.AnomalyLog;
import com.monindo.protocol.bacnet.anomaly.AnomalyReplay;
import com.monindo.protocol.bacnet.anomaly.AnomalyReport;
import com.monindo.protocol.bacnet.apdu.Apdu;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent;
import com.monindo.protocol.bacnet.kb.Hex;
import com.monindo.protocol.bacnet.node.BACnetNode;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** A client with anomaly reports: what it logs for a malformed answer, notification or exchange. */
@Timeout(30)
class ClientAnomalyReportTest {

    private static final int INSTANCE = 1001;
    private static final DeviceIdentifier DEVICE = DeviceIdentifier.of(INSTANCE);
    private static final ObjectIdentifier AV1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
    /** ReadProperty-ACK parameters of AV1 present-value, cut inside the REAL. */
    private static final String CUT_ACK = "0c00800001" + "1955" + "3e4442";

    private FakeDevice device;
    private BACnetClient client;
    private AnomalyLog log;
    private final List<DiagnosticEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        log = AnomalyLog.capture();
        device = new FakeDevice(INSTANCE);
        device.put(AV1, PropertyIdentifier.PRESENT_VALUE.value(), new BACnetValue.Real(21.5f));
        client = builder().anomalyReports(true).build();
        client.connect();
    }

    @AfterEach
    void tearDown() throws Exception {
        client.close();
        device.close();
        log.close();
        assertThat(device.handlerFailures).as("fake device handler failures").isEmpty();
    }

    @Test
    void aMalformedAnswerIsReportedWithItsParametersAndTheDeviceThatSentIt() throws Exception {
        device.handler = (d, from, req) -> {
            d.send(new Apdu.ComplexAck(false, false, req.invokeId(), 0, 0, req.serviceChoice(), Hex.bytes(CUT_ACK)),
                    from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetProtocolException.class)
                .hasMessageMatching("malformed answer: .* \\(report [0-9a-f]{8}\\)");
        String line = log.line(0);
        assertThat(line).contains("https://github.com/monindo/bacnet-java-client/issues/new?");
        AnomalyReport report = AnomalyLog.parse(line);
        assertThat(report.role()).isEqualTo("client");
        assertThat(report.frameAtFault().layer()).isEqualTo("service");
        assertThat(report.frameAtFault().octets()).isEqualTo(Hex.bytes(CUT_ACK));
        assertThat(report.event().pduType()).hasValue("complex-ack");
        assertThat(report.event().service()).hasValue("read-property");
        assertThat(line).contains("\"bacnet-client\":")
                .contains("\"deviceInstance\":" + INSTANCE + ",\"vendorId\":" + FakeDevice.VENDOR_ID + ",")
                .doesNotContain("127.0.0.1");
        AnomalyReplay.Outcome outcome = AnomalyReplay.replay(report);
        assertThat(outcome).isInstanceOf(AnomalyReplay.Outcome.Refused.class);
        assertThat(outcome.stage()).isEqualTo("service");
    }

    @Test
    void aMalformedNotificationIsReportedWithTheWholeFrame() throws Exception {
        // an I-Am cut after its device identifier
        device.send(new Apdu.UnconfirmedRequest(ServiceChoice.I_AM, Hex.bytes("c4020003e9")),
                ((DefaultBACnetClient) client).localAddress());
        AnomalyReport report = log.report(0);
        assertThat(report.frameAtFault().layer()).isEqualTo("bvlc");
        assertThat(report.event().stage()).isEqualTo("service");
        assertThat(report.event().service()).hasValue("i-am");
        assertThat(detailOf(DiagnosticEvent.Kind.MALFORMED_DATAGRAM)).endsWith("(report " + report.id() + ")");
    }

    @Test
    void anAnswerOfAnotherServiceIsReportedAsAnAnomalyOfTheExchange() throws Exception {
        device.handler = (d, from, req) -> {
            d.send(new Apdu.SimpleAck(req.invokeId(), ServiceChoice.WRITE_PROPERTY), from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetTimeoutException.class);
        AnomalyReport report = log.report(0);
        assertThat(report.event().kind()).isEqualTo("SERVICE_MISMATCH");
        assertThat(report.event().stage()).isEqualTo("transaction");
        assertThat(report.event().pduType()).hasValue("simple-ack");
        // the retry gets the same answer: one report
        Thread.sleep(200);
        assertThat(log.lines()).hasSize(1);
    }

    @Test
    void withoutTheOptionNothingIsLoggedAndTheMessageIsUnchanged() throws Exception {
        client.close();
        client = builder().build();
        client.connect();
        device.handler = (d, from, req) -> {
            d.send(new Apdu.ComplexAck(false, false, req.invokeId(), 0, 0, req.serviceChoice(), Hex.bytes(CUT_ACK)),
                    from);
            return true;
        };
        assertThatThrownBy(() -> await(client.readProperty(DEVICE, AV1, PropertyIdentifier.PRESENT_VALUE)))
                .isInstanceOf(BACnetProtocolException.class)
                .hasMessageStartingWith("malformed answer: ")
                .hasMessageNotContaining("(report");
        assertThat(log.lines()).isEmpty();
    }

    @Test
    void onASharedNodeTheNodeDecides() throws Exception {
        BACnetNode node = BACnetNode.builder().bindAddress(InetAddress.getLoopbackAddress()).port(0).build();
        try {
            assertThatThrownBy(() -> BACnetClient.builder().node(node).anomalyReports(true).build())
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("anomalyReports");
        } finally {
            node.close();
        }
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    private BACnetClient.Builder builder() {
        return BACnetClient.builder()
                .bindAddress(InetAddress.getLoopbackAddress())
                .port(0)
                .broadcastAddress(InetAddress.getLoopbackAddress())
                .broadcastPort(device.port())
                .apduTimeout(Duration.ofMillis(300))
                .retries(1)
                .resolveTimeout(Duration.ofMillis(500))
                .diagnosticListener(events::add);
    }

    private String detailOf(DiagnosticEvent.Kind kind) throws InterruptedException {
        for (int i = 0; i < 250; i++) {
            for (DiagnosticEvent e : events) {
                if (e.kind() == kind) {
                    return e.detail();
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no " + kind + " event: " + events);
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        try {
            return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (Exception) e.getCause();
        }
    }
}
