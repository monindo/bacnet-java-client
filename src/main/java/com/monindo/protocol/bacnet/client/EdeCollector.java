package com.monindo.protocol.bacnet.client;

import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ErrorCode;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.ede.EdeDocument;
import com.monindo.protocol.bacnet.ede.EdeHeader;
import com.monindo.protocol.bacnet.ede.EdePoint;
import com.monindo.protocol.bacnet.ede.EdeSet;
import com.monindo.protocol.bacnet.ede.EdeStateText;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

/**
 * Builds the EDE set of a device from what the device answers, with
 * {@link BACnetClient#readObjectList BACnetClient.readObjectList} and {@link BACnetClient#readBatch readBatch}. It only
 * reads: it never writes a property and never subscribes.
 *
 * <p>The result is a whole {@link EdeSet} of layout 2.3: one data point for each object, the state texts of the
 * binary and multi-state objects, and the units and object types in use. Write it with
 * {@link com.monindo.protocol.bacnet.ede.Ede#writeSet Ede.writeSet}.
 *
 * <h2 id="columns">Columns</h2>
 *
 * <table class="striped">
 *   <caption>Where each column of a point comes from</caption>
 *   <thead>
 *     <tr><th scope="col">Column</th><th scope="col">Value</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">keyname, object-name</th><td>Object_Name</td></tr>
 *     <tr><th scope="row">description</th><td>Description</td></tr>
 *     <tr><th scope="row">present-value-default</th><td>Relinquish_Default, when the object has a
 *         Priority_Array</td></tr>
 *     <tr><th scope="row">min-, max-present-value</th><td>Min_Pres_Value, Max_Pres_Value</td></tr>
 *     <tr><th scope="row">hi-limit, low-limit</th><td>High_Limit, Low_Limit</td></tr>
 *     <tr><th scope="row">unit-code</th><td>Units</td></tr>
 *     <tr><th scope="row">notification-class</th><td>Notification_Class</td></tr>
 *     <tr><th scope="row">settable</th><td>{@code Y} when the object has a Priority_Array. {@code N} for the Device
 *         object, and for an object without a Priority_Array that is not a value object. Empty for a value object
 *         without a Priority_Array (an analog, binary, multi-state, integer or other value object): only a write
 *         could tell, and an empty field means that a client may try.</td></tr>
 *     <tr><th scope="row">supports COV</th><td>{@code N} for every point when the Protocol_Services_Supported of
 *         the device does not include SubscribeCOV; {@code N} for the Device object; empty for the others, which
 *         means that they may support it</td></tr>
 *     <tr><th scope="row">state-text-reference</th><td>A row of the state-text file: Inactive_Text and Active_Text
 *         of a binary object, State_Text of a multi-state object. Objects with the same texts share one row; rows
 *         are numbered from 1.</td></tr>
 *     <tr><th scope="row">vendor-specific-address</th><td>Always empty</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>A property that the object does not have, refuses or gives in another type leaves its column empty. The header
 * has the Object_Name of the Device object as project name, {@code 1} as reference version and the UTC date of the
 * collection as last change; {@link EdeSet#withHeader withHeader} replaces it.
 *
 * <p>The class has no state and is thread-safe.
 */
public final class EdeCollector {

    /** Objects asked for by one batch read. */
    private static final int OBJECTS_PER_BATCH = 32;
    private static final int MAX_DEVICE_INSTANCE = ObjectIdentifier.MAX_INSTANCE - 1;

    /** What is read of every object, in this order; {@link #properties} adds what the type has. */
    private static final List<PropertyReference> COMMON = List.of(
            PropertyReference.of(PropertyIdentifier.OBJECT_NAME),
            PropertyReference.of(PropertyIdentifier.DESCRIPTION),
            PropertyReference.of(PropertyIdentifier.UNITS),
            PropertyReference.of(PropertyIdentifier.PRIORITY_ARRAY, 0),
            PropertyReference.of(PropertyIdentifier.RELINQUISH_DEFAULT),
            PropertyReference.of(PropertyIdentifier.MIN_PRES_VALUE),
            PropertyReference.of(PropertyIdentifier.MAX_PRES_VALUE),
            PropertyReference.of(PropertyIdentifier.HIGH_LIMIT),
            PropertyReference.of(PropertyIdentifier.LOW_LIMIT),
            PropertyReference.of(PropertyIdentifier.NOTIFICATION_CLASS));
    private static final int NAME = 0;
    private static final int DESCRIPTION = 1;
    private static final int UNITS = 2;
    private static final int PRIORITY_ARRAY = 3;
    private static final int RELINQUISH_DEFAULT = 4;
    private static final int MIN = 5;
    private static final int MAX = 6;
    private static final int HIGH = 7;
    private static final int LOW = 8;
    private static final int NOTIFICATION_CLASS = 9;
    /** The first result after {@link #COMMON}: the texts, or Protocol_Services_Supported. */
    private static final int EXTRA = COMMON.size();

    private static final Set<ObjectType> BINARY = Set.of(ObjectType.BINARY_INPUT, ObjectType.BINARY_OUTPUT,
            ObjectType.BINARY_VALUE);
    private static final Set<ObjectType> MULTI_STATE = Set.of(ObjectType.MULTI_STATE_INPUT,
            ObjectType.MULTI_STATE_OUTPUT, ObjectType.MULTI_STATE_VALUE);
    /** Types whose present value a client may write without a Priority_Array, if a local policy allows it. */
    private static final Set<ObjectType> VALUE_TYPES = Set.of(ObjectType.ANALOG_VALUE, ObjectType.BINARY_VALUE,
            ObjectType.MULTI_STATE_VALUE, ObjectType.INTEGER_VALUE, ObjectType.POSITIVE_INTEGER_VALUE,
            ObjectType.LARGE_ANALOG_VALUE, ObjectType.CHARACTERSTRING_VALUE, ObjectType.OCTETSTRING_VALUE,
            ObjectType.BITSTRING_VALUE, ObjectType.DATE_VALUE, ObjectType.TIME_VALUE, ObjectType.DATETIME_VALUE,
            ObjectType.DATEPATTERN_VALUE, ObjectType.TIMEPATTERN_VALUE, ObjectType.DATETIMEPATTERN_VALUE);

    private EdeCollector() {
    }

    /**
     * The EDE set of a device: one data point for each object of its Object_List, in its order, with the columns of
     * the {@linkplain ##columns table above}.
     *
     * <p>The call is all or nothing: a failure that is not the error of one property fails it. The objects are read
     * in batches, one batch after the other, within the limits of {@code readBatch}; a device that does not execute
     * ReadPropertyMultiple is read with ReadProperty. Cancelling the result cancels the running read.
     *
     * @param client    the client that reads
     * @param device    the device
     * @param maxPoints most objects to accept, at least 1; a longer Object_List fails with
     *                  {@link BACnetOverloadException} and nothing more is read
     * @return the set, without warnings. The stage fails with {@link BACnetProtocolException} when the Object_List
     *         names the wildcard instance, and with the exception of the read that failed.
     * @throws IllegalArgumentException if {@code maxPoints} is below 1 or the device instance is the wildcard
     */
    public static CompletionStage<EdeSet> collect(BACnetClient client, DeviceIdentifier device, int maxPoints) {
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

    /** What is read of an object of this type. */
    private static List<PropertyReference> properties(ObjectType type) {
        List<PropertyReference> list = new ArrayList<>(COMMON);
        if (BINARY.contains(type)) {
            list.add(PropertyReference.of(PropertyIdentifier.INACTIVE_TEXT));
            list.add(PropertyReference.of(PropertyIdentifier.ACTIVE_TEXT));
        } else if (MULTI_STATE.contains(type)) {
            list.add(PropertyReference.of(PropertyIdentifier.STATE_TEXT));
        } else if (type.equals(ObjectType.DEVICE)) {
            list.add(PropertyReference.of(PropertyIdentifier.PROTOCOL_SERVICES_SUPPORTED));
        }
        return list;
    }

    /** One call of {@link #collect}. */
    private static final class Run {
        final CompletableFuture<EdeSet> result = new CompletableFuture<>();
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

        /** Reads the properties of the next objects that have no answers yet. */
        void batch(List<ObjectIdentifier> objects, List<List<PropertyResult>> answers) {
            if (answers.size() == objects.size()) {
                result.complete(set(device, objects, answers));
                return;
            }
            List<ObjectIdentifier> next = objects.subList(answers.size(),
                    Math.min(answers.size() + OBJECTS_PER_BATCH, objects.size()));
            List<ReadAccessSpecification> specifications = next.stream()
                    .map(o -> new ReadAccessSpecification(o, properties(o.type()))).toList();
            step(client.readBatch(device, specifications), read -> {
                int at = 0;
                for (ReadAccessSpecification specification : specifications) {
                    int size = specification.properties().size();
                    answers.add(List.copyOf(read.subList(at, at + size)));
                    at += size;
                }
                batch(objects, answers);
            });
        }
    }

    private static EdeSet set(DeviceIdentifier device, List<ObjectIdentifier> objects,
                              List<List<PropertyResult>> answers) {
        ObjectIdentifier deviceObject = ObjectIdentifier.of(ObjectType.DEVICE, device.instance());
        String projectName = "";
        Optional<Boolean> cov = Optional.empty();
        for (int i = 0; i < objects.size(); i++) {
            if (objects.get(i).equals(deviceObject)) {
                projectName = text(answers.get(i).get(NAME)).orElse("");
                // Bit 5 of BACnetServicesSupported is SubscribeCOV, the number of the service.
                if (answers.get(i).get(EXTRA).value().orElse(null) instanceof BACnetValue.BitString services
                        && services.length() > ServiceChoice.SUBSCRIBE_COV
                        && !services.get(ServiceChoice.SUBSCRIBE_COV)) {
                    cov = Optional.of(false);
                }
            }
        }
        Map<List<Object>, Integer> rows = new LinkedHashMap<>();
        List<EdeStateText> stateTexts = new ArrayList<>();
        List<EdePoint> points = new ArrayList<>(objects.size());
        for (int i = 0; i < objects.size(); i++) {
            ObjectIdentifier object = objects.get(i);
            List<PropertyResult> read = answers.get(i);
            String name = text(read.get(NAME)).orElse("");
            EdePoint.Builder b = EdePoint.builder(device.instance(), object).keyName(name).objectName(name);
            text(read.get(DESCRIPTION)).ifPresent(b::description);
            unitCode(read.get(UNITS)).ifPresent(b::unitCode);
            number(read.get(MIN)).ifPresent(b::minPresentValue);
            number(read.get(MAX)).ifPresent(b::maxPresentValue);
            number(read.get(HIGH)).ifPresent(b::highLimit);
            number(read.get(LOW)).ifPresent(b::lowLimit);
            notificationClass(read.get(NOTIFICATION_CLASS)).ifPresent(b::notificationClass);
            boolean commandable = read.get(PRIORITY_ARRAY).isSuccess();
            if (commandable) {
                number(read.get(RELINQUISH_DEFAULT)).ifPresent(b::presentValueDefault);
            }
            settable(object, read.get(PRIORITY_ARRAY)).ifPresent(b::settable);
            if (object.type().equals(ObjectType.DEVICE)) {
                b.supportsCov(false);
            } else {
                cov.ifPresent(b::supportsCov);
            }
            stateTexts(object.type(), read).ifPresent(texts -> {
                List<Object> key = List.of(BINARY.contains(object.type()), texts);
                Integer reference = rows.get(key);
                if (reference == null) {
                    reference = rows.size() + 1;
                    rows.put(key, reference);
                    stateTexts.add(new EdeStateText(reference, texts));
                }
                b.stateTextReference(reference);
            });
            points.add(b.build());
        }
        EdeHeader header = new EdeHeader(projectName, "1", LocalDate.now(ZoneOffset.UTC).toString(), "");
        return EdeSet.of(new EdeDocument(header, points), stateTexts);
    }

    /** The settable column; empty when the answer tells nothing. */
    private static Optional<Boolean> settable(ObjectIdentifier object, PropertyResult priorityArray) {
        if (object.type().equals(ObjectType.DEVICE)) {
            return Optional.of(false);
        }
        if (priorityArray.isSuccess()) {
            return Optional.of(true);
        }
        boolean unknown = priorityArray.error().orElseThrow().errorCode().equals(ErrorCode.UNKNOWN_PROPERTY);
        return unknown && !VALUE_TYPES.contains(object.type()) ? Optional.of(false) : Optional.empty();
    }

    /** The texts of a binary object (inactive, active) or of a multi-state object; empty if one is missing. */
    private static Optional<List<String>> stateTexts(ObjectType type, List<PropertyResult> read) {
        if (BINARY.contains(type)) {
            Optional<String> inactive = text(read.get(EXTRA));
            Optional<String> active = text(read.get(EXTRA + 1));
            return inactive.isPresent() && active.isPresent()
                    ? Optional.of(List.of(inactive.get(), active.get())) : Optional.empty();
        }
        if (MULTI_STATE.contains(type)
                && read.get(EXTRA).value().orElse(null) instanceof BACnetValue.ValueList list
                && !list.values().isEmpty()) {
            List<String> texts = new ArrayList<>(list.values().size());
            for (BACnetValue value : list.values()) {
                if (!(value instanceof BACnetValue.CharacterString s) || s.text() == null) {
                    return Optional.empty();
                }
                texts.add(s.text());
            }
            return Optional.of(List.copyOf(texts));
        }
        return Optional.empty();
    }

    private static Optional<String> text(PropertyResult r) {
        return r.value().orElse(null) instanceof BACnetValue.CharacterString s
                ? Optional.ofNullable(s.text()) : Optional.empty();
    }

    private static Optional<Double> number(PropertyResult r) {
        double n = switch (r.value().orElse(null)) {
            // Through the text of the float, so that 0.1 stays 0.1.
            case BACnetValue.Real v -> Double.parseDouble(Float.toString(v.value()));
            case BACnetValue.DoubleValue v -> v.value();
            case BACnetValue.Unsigned v when v.value() >= 0 -> v.value();
            case BACnetValue.Signed v -> v.value();
            // The Relinquish_Default of a binary or multi-state object.
            case BACnetValue.Enumerated v when v.value() >= 0 -> v.value();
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
