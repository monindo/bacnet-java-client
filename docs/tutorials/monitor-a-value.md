# Tutorial: monitor a value with COV

In this tutorial, you subscribe to change-of-value (COV) notifications of an object. The device then sends each
change to your program, so your program does not poll. At the end, you know how the client delivers notifications
through `java.util.concurrent.Flow`.

Time: about 15 minutes.

## Before you start

- Do [Tutorial: read and write a value](first-client.md) first. This tutorial starts from its program.
- The device must support SubscribeCOV for an Analog Value object. Most simulators do.

## Step 1: Start from a connected client

Use this program. Put your own address and device instance:

```java
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.client.BACnetClient;
import com.monindo.protocol.bacnet.client.CovNotification;
import com.monindo.protocol.bacnet.client.CovOptions;
import java.net.InetAddress;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;

public class MonitorValue {
    public static void main(String[] args) throws Exception {
        try (BACnetClient client = BACnetClient.builder()
                .bindAddress(InetAddress.getByName("192.168.10.5"))
                .anomalyReports(true)
                .build()) {
            client.connect();
            DeviceIdentifier device = DeviceIdentifier.of(1001);
            ObjectIdentifier av1 = ObjectIdentifier.of(ObjectType.ANALOG_VALUE, 1);
            // the next steps go here
        }
    }
}
```

## Step 2: Make the publisher

Add this line:

```java
            Flow.Publisher<CovNotification> publisher = client.subscribeCov(device, av1,
                    CovOptions.defaults().confirmed(true).lifetime(Duration.ofMinutes(10)));
```

Nothing goes on the network yet. The client subscribes in the device only when a subscriber comes.

The options ask for confirmed notifications and a lifetime of 10 minutes. The client renews the subscription before
it ends, so the lifetime does not limit how long you monitor.

## Step 3: Subscribe

Add a subscriber that prints each notification. The latch keeps the program alive for five notifications:

```java
            CountDownLatch five = new CountDownLatch(5);
            publisher.subscribe(new Flow.Subscriber<>() {
                public void onSubscribe(Flow.Subscription s) {
                    s.request(Long.MAX_VALUE);
                }
                public void onNext(CovNotification n) {
                    System.out.println(n.object() + " " + n.values());
                    five.countDown();
                }
                public void onError(Throwable t) {
                    System.out.println("Subscription failed: " + t);
                    while (five.getCount() > 0) {
                        five.countDown();
                    }
                }
                public void onComplete() {
                }
            });
            five.await();
```

Run the program. The device sends a first notification at once, with the current values. You see a line such as
`analog-value,1 [PropertyValue[...present-value... Real[value=21.5] ...], ...]`.

## Step 4: Make a change

While the program runs, change the present value of the object. Use the device tool, or a second program that
writes as in the first tutorial. The program prints one line for each change.

The device decides when a value changed enough. For an analog object, its COV_Increment property sets the step.

## Step 5: Stop

After five notifications, the program leaves the `try` block. `close()` cancels the subscription in the device and
calls `onComplete()`.

To stop the subscription without closing the client, keep the `Flow.Subscription` from `onSubscribe` and call
`cancel()` on it.

## What you learned

- `subscribeCov` gives a publisher. Each subscriber gets its own subscription in the device.
- The client renews the subscription and makes it again after a reconnect.
- Notifications come on the callback executor, not on the receive thread.

## Next steps

- [Subscribe to changes of value](../how-to/subscribe-to-cov.md): one property, COV increment, slow subscribers.
- [COV subscriptions](../explanation/cov-subscriptions.md): how renewal and matching work.
