package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;

/** A publisher that broadcasts items to its current subscribers, each through a {@link BoundedSubscription}. */
final class HotPublisher<T> implements Flow.Publisher<T> {

    private final CopyOnWriteArrayList<BoundedSubscription<T>> subscriptions = new CopyOnWriteArrayList<>();
    private final CallbackDispatcher dispatcher;
    private final int capacity;
    private final OverflowPolicy policy;
    private final int maxSubscribers;
    private final BoundedSubscription.Hooks hooks;
    /** Guarded by this. */
    private boolean closed;

    HotPublisher(CallbackDispatcher dispatcher, int capacity, OverflowPolicy policy, int maxSubscribers,
                 BoundedSubscription.Hooks hooks) {
        this.dispatcher = dispatcher;
        this.capacity = capacity;
        this.policy = policy;
        this.maxSubscribers = maxSubscribers;
        this.hooks = hooks;
    }

    @Override
    public void subscribe(Flow.Subscriber<? super T> subscriber) {
        Objects.requireNonNull(subscriber, "subscriber");
        BoundedSubscription<T>[] holder = newHolder();
        BoundedSubscription<T> s = new BoundedSubscription<>(subscriber, dispatcher, capacity, policy,
                () -> subscriptions.remove(holder[0]), hooks);
        holder[0] = s;
        BACnetException refused = null;
        synchronized (this) { // with complete(): a subscriber is refused, or gets the end of the publisher
            if (closed) {
                refused = new BACnetClosedException("client closed");
            } else if (subscriptions.size() >= maxSubscribers) {
                refused = new BACnetOverloadException("more than " + maxSubscribers + " subscribers");
            } else {
                subscriptions.add(s);
            }
        }
        s.start();
        if (refused != null) {
            s.error(refused);
        }
    }

    @SuppressWarnings("unchecked")
    private BoundedSubscription<T>[] newHolder() {
        return (BoundedSubscription<T>[]) new BoundedSubscription<?>[1];
    }

    void publish(T item) {
        for (BoundedSubscription<T> s : subscriptions) {
            s.offer(item);
        }
    }

    void complete() {
        List<BoundedSubscription<T>> ended;
        synchronized (this) {
            closed = true;
            ended = List.copyOf(subscriptions);
            subscriptions.clear();
        }
        ended.forEach(BoundedSubscription::complete);
    }

    int subscriberCount() {
        return subscriptions.size();
    }
}
