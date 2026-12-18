package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.ede.EdePoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/**
 * Builds the EDE data points of a device from what the device answers, with {@link BACnetClient#readObjectList} and
 * {@link BACnetClient#readBatch}. It only reads.
 */
public final class EdeCollector {

    /** Objects asked for by one batch read. */
    private static final int OBJECTS_PER_BATCH = 32;
    private static final int MAX_DEVICE_INSTANCE = ObjectIdentifier.MAX_INSTANCE - 1;

    /** What is read of each object, in the order that {@link #point} takes the results. */
    private static final List<PropertyReference> PROPERTIES = List.of(
            PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
            PropertyReference.of(PropertyIdentifier.DESCRIPTION),
            PropertyReference.of(PropertyIdentifier.UNITS),
            PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 0),
            PropertyReference.of(PropertyIdentifier.MIN_PRES_VALUE),
            PropertyReference.of(PropertyIdentifier.MAX_PRES_VALUE),
            PropertyReference.of(PropertyIdentifier.HIGH_LIMIT),
            PropertyReference.of(PropertyIdentifier.LOW_LIMIT),
            PropertyReference.of(PropertyIdentifier.NOTIFICATION_CLASS));

    private EdeCollector() {
    }

    /**
     * One data point for each object of the Object_List of {@code device}, in its order. The key name and the object
     * name are the Object_Name. A point is commandable when the object has a priority array. A property that the
     * object does not have, refuses or gives in another type leaves its column empty. The default present value, the
     * COV support, the state-text reference and the vendor address are always empty.
     *
     * <p>The call is all or nothing: a failure that is not the error of one property fails it. The objects are read
     * in batches, one batch after the other, within the limits of {@code readBatch}. Cancelling the result cancels
     * the running read.
     *
     * @param client    the client that reads
     * @param device    the device
     * @param maxPoints most objects to accept, at least 1; a longer Object_List fails with
     *                  {@link BACnetOverloadException} and nothing more is read
     * @return the points; put them into an {@link com.monindo.protocol.bacnet.ede.EdeDocument} of layout version 4,
     *         which holds the notification class
     * @throws IllegalArgumentException if {@code maxPoints} is below 1 or the device instance is the wildcard
     */
    public static CompletionStage<List<EdePoint>> collect(BACnetClient client, DeviceIdentifier device,
                                                          int maxPoints) {
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(device, "device");
        if (maxPoints < 1 || device.instance() > MAX_DEVICE_INSTANCE) {
            throw new IllegalArgumentException("maxPoints below 1 or wildcard device instance");
        }
        Run run = new Run(client, device);
        run.step(client.readObjectList(device), objects -> {
            if (objects.size() > maxPoints) {
                run.result.completeExceptionally(new BACnetOverloadException(
                        "the device has more than " + maxPoints + " objects"));
            } else if (objects.stream().anyMatch(o -> o.instance() == ObjectIdentifier.WILDCARD_INSTANCE)) {
                run.result.completeExceptionally(
                        new BACnetProtocolException("Object_List names the wildcard instance"));
            } else {
                run.batch(objects, new ArrayList<>(objects.size()));
            }
        });
        return run.result;
    }

    /** One call of {@link #collect}. */
    private static final class Run {
        final CompletableFuture<List<EdePoint>> result = new CompletableFuture<>();
        private final BACnetClient client;
        private final DeviceIdentifier device;
        private volatile CompletableFuture<?> running;

        Run(BACnetClient client, DeviceIdentifier device) {
            this.client = client;
            this.device = device;
            result.whenComplete((v, e) -> {
                CompletableFuture<?> current = running;
                if (current != null) {
                    current.cancel(false);
                }
            });
        }

        <V> void step(CompletionStage<V> stage, Consumer<V> next) {
            CompletableFuture<V> request = stage.toCompletableFuture();
            running = request;
            if (result.isDone()) {
                request.cancel(false);
            }
            request.whenComplete((value, error) -> {
                if (result.isDone()) {
                    return;
                }
                if (error != null) {
                    result.completeExceptionally(error instanceof CompletionException && error.getCause() != null
                            ? error.getCause() : error);
                    return;
                }
                try {
                    next.accept(value);
                } catch (RuntimeException e) {
                    result.completeExceptionally(e);
                }
            });
        }

        /** Reads the properties of the next objects that have no point yet. */
        void batch(List<ObjectIdentifier> objects, List<EdePoint> points) {
            if (points.size() == objects.size()) {
                result.complete(List.copyOf(points));
                return;
            }
            List<ObjectIdentifier> next = objects.subList(points.size(),
                    Math.min(points.size() + OBJECTS_PER_BATCH, objects.size()));
            List<ReadAccessSpecification> specifications = next.stream()
                    .map(o -> new ReadAccessSpecification(o, PROPERTIES)).toList();
            step(client.readBatch(device, specifications), answers -> {
                for (int i = 0; i < next.size(); i++) {
                    points.add(point(device, next.get(i),
                            answers.subList(i * PROPERTIES.size(), (i + 1) * PROPERTIES.size())));
                }
                batch(objects, points);
            });
        }
    }

    private static EdePoint point(DeviceIdentifier device, ObjectIdentifier object, List<PropertyResult> read) {
        String name = text(read.get(0)).orElse("");
        return new EdePoint(name, device.instance(), name, object, text(read.get(1)), Optional.empty(),
                number(read.get(4)), number(read.get(5)), commandable(read.get(3)), Optional.empty(),
                number(read.get(6)), number(read.get(7)), Optional.empty(), unitCode(read.get(2)), Optional.empty(),
                notificationClass(read.get(8)));
    }

    private static Optional<String> text(PropertyResult r) {
        return r.value().orElse(null) instanceof BACnetValue.CharacterString s
                ? Optional.ofNullable(s.text()) : Optional.empty();
    }

    /** The priority array has elements, or does not exist; any other answer tells nothing. */
    private static Optional<Boolean> commandable(PropertyResult r) {
        if (r.isSuccess()) {
            return Optional.of(true);
        }
        return r.error().orElseThrow().errorCode().equals(ErrorCode.UNKNOWN_PROPERTY)
                ? Optional.of(false) : Optional.empty();
    }

    private static Optional<Double> number(PropertyResult r) {
        double n = switch (r.value().orElse(null)) {
            // Through the text of the float, so that 0.1 stays 0.1.
            case BACnetValue.Real v -> Double.parseDouble(Float.toString(v.value()));
            case BACnetValue.DoubleValue v -> v.value();
            case BACnetValue.Unsigned v when v.value() >= 0 -> v.value();
            case BACnetValue.Signed v -> v.value();
            case null, default -> Double.NaN;
        };
        return Double.isFinite(n) ? Optional.of(n) : Optional.empty();
    }

    private static OptionalInt unitCode(PropertyResult r) {
        return r.value().orElse(null) instanceof BACnetValue.Enumerated e
                ? within(e.value(), 0xFFFF) : OptionalInt.empty();
    }

    private static OptionalInt notificationClass(PropertyResult r) {
        return r.value().orElse(null) instanceof BACnetValue.Unsigned u
                ? within(u.value(), ObjectIdentifier.MAX_INSTANCE) : OptionalInt.empty();
    }

    private static OptionalInt within(long value, int max) {
        return value >= 0 && value <= max ? OptionalInt.of((int) value) : OptionalInt.empty();
    }
}
