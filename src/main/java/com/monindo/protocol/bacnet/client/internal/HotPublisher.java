package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetClosedException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.client.OverflowPolicy;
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
    private volatile boolean closed;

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
        if (closed) {
            s.start();
            s.error(new BACnetClosedException("client closed"));
            return;
        }
        synchronized (this) {
            if (subscriptions.size() >= maxSubscribers) {
                s.start();
                s.error(new BACnetOverloadException("more than " + maxSubscribers + " subscribers"));
                return;
            }
            subscriptions.add(s);
        }
        s.start();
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
        closed = true;
        for (BoundedSubscription<T> s : subscriptions) {
            s.complete();
        }
        subscriptions.clear();
    }

    int subscriberCount() {
        return subscriptions.size();
    }
}
