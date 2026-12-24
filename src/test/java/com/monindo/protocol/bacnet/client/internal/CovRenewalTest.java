package com.monindo.protocol.bacnet.client.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.monindo.protocol.bacnet.BACnetAddress;
import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.Segmentation;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import com.monindo.protocol.bacnet.client.DiscoveredDevice;
import com.monindo.protocol.bacnet.support.Diagnostics;
import java.net.InetAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The renewal timers of the COV manager: the test decides when each subscription request is answered. */
class CovRenewalTest {

    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1);
    private final List<CompletableFuture<DiscoveredDevice>> requests = new ArrayList<>();
    private final DeviceIdentifier device = DeviceIdentifier.of(1234);
    private final DiscoveredDevice binding = new DiscoveredDevice(device,
            BACnetAddress.ip(InetAddress.getLoopbackAddress(), 47809), 1476, Segmentation.NONE, 999, Instant.EPOCH);

    @AfterEach
    void stop() {
        scheduler.shutdownNow();
    }

    @Test
    void aRenewalThatFailsAfterTheNextConnectLeavesOneTimer() {
        scheduler.setRemoveOnCancelPolicy(true);
        CovManager cov = manager();
        cov.publisher(device, ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 1), CovOptions.defaults())
                .subscribe(new Ignore());
        requests.get(0).complete(binding);
        assertThat(scheduler.getQueue()).hasSize(1);

        cov.onConnected(); // a renewal is now in flight
        cov.onDisconnected();
        cov.onConnected(); // the next connect, before the failure of the renewal is delivered
        requests.get(1).completeExceptionally(new BACnetClosedException("client disconnected"));
        requests.get(2).complete(binding);

        assertThat(scheduler.getQueue()).hasSize(1);
    }

    private CovManager manager() {
        CovManager.Requester requester = new CovManager.Requester() {
            @Override
            public CompletableFuture<DiscoveredDevice> confirmed(DeviceIdentifier d, int serviceChoice,
                                                                 Function<DiscoveredDevice, byte[]> encoder) {
                CompletableFuture<DiscoveredDevice> f = new CompletableFuture<>();
                requests.add(f);
                return f;
            }

            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public Optional<DiscoveredDevice> binding(DeviceIdentifier d) {
                return Optional.of(binding);
            }
        };
        CallbackDispatcher dispatcher = new CallbackDispatcher(Runnable::run, null, e -> { }, () -> { }, () -> { }, 100);
        Diagnostics diagnostics = new Diagnostics(e -> { }, Runnable::run, () -> { }, () -> { }, 100);
        return new CovManager(requester, ClientLimits.defaults(), dispatcher, scheduler, diagnostics, new Stats(),
                new BoundedSubscription.Hooks() {
                    @Override
                    public void dropped() {
                    }

                    @Override
                    public void subscriberFailed() {
                    }
                });
    }

    private static final class Ignore implements Flow.Subscriber<CovNotification> {
        @Override
        public void onSubscribe(Flow.Subscription s) {
            s.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(CovNotification item) {
        }

        @Override
        public void onError(Throwable t) {
        }

        @Override
        public void onComplete() {
        }
    }
}
