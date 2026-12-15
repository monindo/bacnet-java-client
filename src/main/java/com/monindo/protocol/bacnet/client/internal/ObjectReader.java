package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.AbortReason;
import com.monindo.protocol.bacnet.BACnetAbortException;
import com.monindo.protocol.bacnet.BACnetErrorException;
import com.monindo.protocol.bacnet.BACnetOverloadException;
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetRejectException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.PropertyIdentifier;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.RejectReason;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.client.ClientLimits;
import com.monindo.protocol.bacnet.diagnostics.DiagnosticEvent.Kind;
import com.monindo.protocol.bacnet.support.Diagnostics;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Object_List discovery and batch reads, built on ReadProperty and ReadPropertyMultiple. Both are all or nothing: the
 * first failure that is not the error of a single property fails the call and cancels what is still running.
 *
 * <p>No step has a deadline of its own: every request ends (answer, transaction timeout, resolution timeout,
 * disconnect), and its completion is never dropped, so the next step always runs.
 */
final class ObjectReader {

    private final RequestEngine engine;
    private final PropertyServices properties;
    private final ClientLimits limits;
    private final Stats stats;
    private final Diagnostics diagnostics;
    private final AtomicInteger operations = new AtomicInteger();

    ObjectReader(RequestEngine engine, PropertyServices properties, ClientLimits limits, Stats stats,
                 Diagnostics diagnostics) {
        this.engine = engine;
        this.properties = properties;
        this.limits = limits;
        this.stats = stats;
        this.diagnostics = diagnostics;
    }

    /** One call of a helper: its result and the requests it has running. */
    private final class Call<T> {
        final CompletableFuture<T> result = new CompletableFuture<>();
        private final Set<CompletableFuture<?>> running = ConcurrentHashMap.newKeySet();
        private final AtomicBoolean released = new AtomicBoolean();

        Call() {
            result.whenComplete((v, e) -> {
                release();
                running.forEach(f -> f.cancel(false));
            });
        }

        /** Frees the slot before the result completes, so that an action on the result can start the next call. */
        private void release() {
            if (released.compareAndSet(false, true)) {
                operations.decrementAndGet();
            }
        }

        void succeed(T value) {
            release();
            result.complete(value);
        }

        void fail(Throwable failure) {
            release();
            result.completeExceptionally(failure);
        }

        /** Runs {@code next} with the outcome of {@code request}, unless the call is over by then. */
        <V> void step(CompletableFuture<V> request, BiConsumer<V, Throwable> next) {
            running.add(request);
            if (result.isDone()) {
                request.cancel(false);
            }
            request.whenComplete((value, error) -> {
                running.remove(request);
                if (result.isDone()) {
                    return;
                }
                try {
                    next.accept(value, error == null ? null : RequestEngine.unwrap(error));
                } catch (RuntimeException e) {
                    fail(e);
                }
            });
        }
    }

    private <T> CompletableFuture<T> start(Consumer<Call<T>> body) {
        if (engine.isSaturated()) {
            return engine.refuseSaturated();
        }
        int max = limits.maxConcurrentHelperOperations();
        if (operations.getAndUpdate(n -> n < max ? n + 1 : n) >= max) {
            return overload("more than " + max + " object list and batch reads at once");
        }
        Call<T> call = new Call<>();
        try {
            body.accept(call);
        } catch (RuntimeException e) {
            call.fail(e);
        }
        return call.result;
    }

    private <T> CompletableFuture<T> overload(String detail) {
        return CompletableFuture.failedFuture(refused(detail));
    }

    private BACnetOverloadException refused(String detail) {
        stats.overloadRejections.increment();
        diagnostics.emit(Kind.OVERLOAD, null, detail);
        return new BACnetOverloadException(detail);
    }

    // ---- Object_List --------------------------------------------------------------------------------------------

    CompletableFuture<List<ObjectIdentifier>> readObjectList(DeviceIdentifier device) {
        Objects.requireNonNull(device, "device");
        return start(call -> call.step(read(device, device.objectIdentifier(),
                PropertyReference.of(PropertyIdentifier.OBJECT_LIST, 0)), (value, error) -> {
                    if (error != null) {
                        call.fail(error);
                    } else if (!(value instanceof BACnetValue.Unsigned count) || count.value() < 0) {
                        call.fail(new BACnetProtocolException("Object_List length is not an unsigned number"));
                    } else if (count.value() > limits.maxObjectListSize()) {
                        // The count comes from the device: checked before anything is sized from it.
                        call.fail(refused(tooManyObjects()));
                    } else if (count.value() == 0) {
                        call.succeed(List.of());
                    } else if (count.value() >= limits.maxDecodedValues()) {
                        walk(call, device, (int) count.value()); // one answer could not be decoded
                    } else {
                        readWhole(call, device, (int) count.value());
                    }
                }));
    }

    private String tooManyObjects() {
        return "Object_List has more than " + limits.maxObjectListSize() + " elements";
    }

    private CompletableFuture<BACnetValue> read(DeviceIdentifier device, ObjectIdentifier object,
                                                PropertyReference property) {
        return properties.readProperty(device, object, property).toCompletableFuture();
    }

    private void readWhole(Call<List<ObjectIdentifier>> call, DeviceIdentifier device, int count) {
        call.step(read(device, device.objectIdentifier(), PropertyReference.of(PropertyIdentifier.OBJECT_LIST)),
                (value, error) -> {
                    if (error == null) {
                        List<BACnetValue> elements =
                                value instanceof BACnetValue.ValueList list ? list.values() : List.of(value);
                        if (elements.size() > limits.maxObjectListSize()) {
                            call.fail(refused(tooManyObjects()));
                        } else {
                            finishList(call, elements);
                        }
                    } else if (tooLarge(error)) {
                        walk(call, device, count);
                    } else {
                        call.fail(error);
                    }
                });
    }

    /** Reads the array element by element, in batches. */
    private void walk(Call<List<ObjectIdentifier>> call, DeviceIdentifier device, int count) {
        List<Reference> references = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            references.add(new Reference(device.objectIdentifier(),
                    PropertyReference.of(PropertyIdentifier.OBJECT_LIST, i)));
        }
        new Batch(call, device, references, results -> {
            List<BACnetValue> elements = new ArrayList<>(results.size());
            for (PropertyResult r : results) {
                if (!r.isSuccess()) {
                    call.fail(new BACnetErrorException(r.error().orElseThrow(), ServiceChoice.READ_PROPERTY, null));
                    return;
                }
                elements.add(r.value().orElseThrow());
            }
            finishList(call, elements);
        }).pump();
    }

    private static void finishList(Call<List<ObjectIdentifier>> call, List<BACnetValue> elements) {
        Set<ObjectIdentifier> objects = new LinkedHashSet<>();
        for (BACnetValue element : elements) {
            if (!(element instanceof BACnetValue.ObjectId id)) {
                call.fail(new BACnetProtocolException("Object_List element is not an object identifier"));
                return;
            }
            objects.add(id.value());
        }
        call.succeed(List.copyOf(objects));
    }

    // ---- batch --------------------------------------------------------------------------------------------------

    CompletableFuture<List<PropertyResult>> readBatch(DeviceIdentifier device,
                                                      List<ReadAccessSpecification> specifications) {
        Objects.requireNonNull(device, "device");
        List<ReadAccessSpecification> specs = List.copyOf(specifications);
        if (specs.isEmpty()) {
            throw new IllegalArgumentException("at least one specification");
        }
        long total = 0;
        for (ReadAccessSpecification spec : specs) {
            total += spec.properties().size();
        }
        if (total > limits.maxBatchReferences()) {
            return overload("more than " + limits.maxBatchReferences() + " properties in one batch");
        }
        List<Reference> references = new ArrayList<>((int) total);
        for (ReadAccessSpecification spec : specs) {
            for (PropertyReference property : spec.properties()) {
                PropertyIdentifier id = property.property();
                if (PropertyIdentifier.ALL.equals(id) || PropertyIdentifier.REQUIRED.equals(id)
                        || PropertyIdentifier.OPTIONAL.equals(id)) {
                    throw new IllegalArgumentException("a batch read takes named properties, not " + id.name());
                }
                references.add(new Reference(spec.object(), property));
            }
        }
        return start(call -> new Batch(call, device, references, call::succeed).pump());
    }

    private record Reference(ObjectIdentifier object, PropertyReference property) {
    }

    /** References {@code from} (included) to {@code to} (excluded), read by one request. */
    private record Chunk(int from, int to) {
        int size() {
            return to - from;
        }
    }

    private final class Batch {
        private final Call<?> call;
        private final DeviceIdentifier device;
        private final List<Reference> references;
        private final PropertyResult[] results;
        private final Consumer<List<PropertyResult>> done;
        private final ArrayDeque<Chunk> waiting = new ArrayDeque<>();
        private final AtomicInteger wip = new AtomicInteger();
        private int active;
        private int missing;
        /** The device does not execute ReadPropertyMultiple: one ReadProperty per reference. */
        private boolean single;

        Batch(Call<?> call, DeviceIdentifier device, List<Reference> references,
              Consumer<List<PropertyResult>> done) {
            this.call = call;
            this.device = device;
            this.references = references;
            this.results = new PropertyResult[references.size()];
            this.done = done;
            this.missing = references.size();
            for (int from = 0; from < references.size(); from += limits.propertiesPerRequest()) {
                waiting.add(new Chunk(from, Math.min(from + limits.propertiesPerRequest(), references.size())));
            }
        }

        /** Sends waiting chunks. A request that fails at once re-enters here: the loop replaces the recursion. */
        void pump() {
            if (wip.getAndIncrement() != 0) {
                return;
            }
            int entries = 1;
            do {
                for (Chunk chunk = next(); chunk != null; chunk = next()) {
                    send(chunk);
                }
                entries = wip.addAndGet(-entries);
            } while (entries != 0);
        }

        private synchronized Chunk next() {
            if (call.result.isDone() || active >= limits.maxConcurrentBatchChunks()) {
                return null;
            }
            Chunk chunk = waiting.poll();
            while (chunk != null && single && chunk.size() > 1) {
                for (int i = chunk.to() - 1; i >= chunk.from(); i--) {
                    waiting.addFirst(new Chunk(i, i + 1));
                }
                chunk = waiting.poll();
            }
            if (chunk != null) {
                active++;
            }
            return chunk;
        }

        private void send(Chunk chunk) {
            if (chunk.size() == 1) {
                readOne(chunk);
                return;
            }
            List<ReadAccessSpecification> specs = group(chunk);
            call.step(properties.readPropertyMultiple(device, specs).toCompletableFuture(), (answer, error) -> {
                if (error == null) {
                    accept(chunk, answer);
                } else if (tooLarge(error)
                        || error instanceof BACnetProtocolException && !properties.fits(device, specs)) {
                    int middle = chunk.from() + chunk.size() / 2;
                    again(new Chunk(chunk.from(), middle), new Chunk(middle, chunk.to()));
                } else if (error instanceof BACnetRejectException r
                        && RejectReason.UNRECOGNIZED_SERVICE.equals(r.reason())) {
                    synchronized (this) {
                        single = true;
                    }
                    again(chunk);
                } else if (error instanceof BACnetErrorException) {
                    // An Error for the whole request: read this chunk property by property to get each error.
                    Chunk[] ones = new Chunk[chunk.size()];
                    for (int i = 0; i < ones.length; i++) {
                        ones[i] = new Chunk(chunk.from() + i, chunk.from() + i + 1);
                    }
                    again(ones);
                } else {
                    call.fail(error);
                }
            });
        }

        private void readOne(Chunk chunk) {
            Reference r = references.get(chunk.from());
            call.step(read(device, r.object(), r.property()), (value, error) -> {
                if (error == null) {
                    results[chunk.from()] = PropertyResult.success(r.object(), r.property(), value);
                } else if (error instanceof BACnetErrorException e) {
                    results[chunk.from()] = PropertyResult.failure(r.object(), r.property(), e.error());
                } else {
                    call.fail(error);
                    return;
                }
                completed(chunk);
            });
        }

        /** One specification per run of references to the same object. */
        private List<ReadAccessSpecification> group(Chunk chunk) {
            List<ReadAccessSpecification> specs = new ArrayList<>();
            List<PropertyReference> run = new ArrayList<>();
            for (int i = chunk.from(); i < chunk.to(); i++) {
                Reference r = references.get(i);
                run.add(r.property());
                if (i + 1 == chunk.to() || !references.get(i + 1).object().equals(r.object())) {
                    specs.add(new ReadAccessSpecification(r.object(), run));
                    run.clear();
                }
            }
            return specs;
        }

        /** Takes the answer of a chunk, which must hold the references asked for, in order. */
        private void accept(Chunk chunk, List<PropertyResult> answer) {
            boolean echoes = answer.size() == chunk.size();
            for (int i = 0; echoes && i < answer.size(); i++) {
                Reference asked = references.get(chunk.from() + i);
                PropertyResult got = answer.get(i);
                echoes = got.reference().equals(asked.property()) && (got.object().equals(asked.object())
                        || asked.object().instance() == ObjectIdentifier.WILDCARD_INSTANCE
                        && got.object().type().equals(asked.object().type()));
            }
            if (!echoes) {
                call.fail(new BACnetProtocolException("ReadPropertyMultiple-ACK does not echo the request"));
                return;
            }
            for (int i = 0; i < answer.size(); i++) {
                results[chunk.from() + i] = answer.get(i);
            }
            completed(chunk);
        }

        private void again(Chunk... chunks) {
            synchronized (this) {
                active--;
                for (int i = chunks.length - 1; i >= 0; i--) {
                    waiting.addFirst(chunks[i]);
                }
            }
            pump();
        }

        private void completed(Chunk chunk) {
            boolean last;
            synchronized (this) {
                active--;
                missing -= chunk.size();
                last = missing == 0;
            }
            if (last) {
                done.accept(List.of(results));
            } else {
                pump();
            }
        }
    }

    /** Whether the answer (or the request) was too large: asking for less can succeed. */
    private static boolean tooLarge(Throwable error) {
        if (error instanceof BACnetAbortException a) {
            return AbortReason.SEGMENTATION_NOT_SUPPORTED.equals(a.reason())
                    || AbortReason.BUFFER_OVERFLOW.equals(a.reason())
                    || AbortReason.APDU_TOO_LONG.equals(a.reason());
        }
        return error instanceof BACnetRejectException r && RejectReason.BUFFER_OVERFLOW.equals(r.reason());
    }
}
