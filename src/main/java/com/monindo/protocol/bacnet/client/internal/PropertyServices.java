package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.Priority;
import com.monindo.protocol.bacnet.PropertyReference;
import com.monindo.protocol.bacnet.PropertyResult;
import com.monindo.protocol.bacnet.RangeSpec;
import com.monindo.protocol.bacnet.ReadAccessSpecification;
import com.monindo.protocol.bacnet.ReadRangeResult;
import com.monindo.protocol.bacnet.WriteAccessSpecification;
import com.monindo.protocol.bacnet.apdu.ApduParams;
import com.monindo.protocol.bacnet.apdu.PropertyCodec;
import com.monindo.protocol.bacnet.apdu.RangeCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import com.monindo.protocol.bacnet.codec.EncodeException;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * ReadProperty, ReadPropertyMultiple, WriteProperty, WritePropertyMultiple and ReadRange.
 */
final class PropertyServices {

    private final RequestEngine engine;
    private final ClientConfig config;

    PropertyServices(RequestEngine engine, ClientConfig config) {
        this.engine = engine;
        this.config = config;
    }

    CompletionStage<BACnetValue> readProperty(DeviceIdentifier device, ObjectIdentifier object,
                                                     PropertyReference property) {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        return engine.request(device, ServiceChoice.READ_PROPERTY,
                d -> PropertyCodec.encodeReadProperty(object, property, engine.capacity(d)),
                (d, params) -> {
                    if (params == null) {
                        throw new BACnetProtocolException("SimpleACK to ReadProperty");
                    }
                    PropertyCodec.ReadPropertyAck ack = PropertyCodec.decodeReadPropertyAck(params, engine.decodeLimits());
                    boolean objectMatches = ack.object().equals(object)
                            || (object.instance() == ObjectIdentifier.WILDCARD_INSTANCE
                            && ack.object().type().equals(object.type()));
                    if (!objectMatches || !ack.property().equals(property.property())
                            || !ack.arrayIndex().equals(property.arrayIndex())) {
                        throw new BACnetProtocolException("ReadProperty-ACK does not echo the request");
                    }
                    return ApduParams.toValue(ack.values());
                });
    }

    /** Whether a ReadPropertyMultiple of {@code specifications} fits in a request to the device, if it is known. */
    boolean fits(DeviceIdentifier device, List<ReadAccessSpecification> specifications) {
        return engine.binding(device).map(d -> {
            try {
                PropertyCodec.encodeReadPropertyMultiple(specifications, engine.capacity(d));
                return true;
            } catch (EncodeException e) {
                return false;
            }
        }).orElse(true);
    }

    CompletionStage<List<PropertyResult>> readPropertyMultiple(DeviceIdentifier device,
                                                                      List<ReadAccessSpecification> specifications) {
        List<ReadAccessSpecification> specs = List.copyOf(specifications);
        if (specs.isEmpty()) {
            throw new IllegalArgumentException("at least one specification");
        }
        return engine.request(device, ServiceChoice.READ_PROPERTY_MULTIPLE,
                d -> PropertyCodec.encodeReadPropertyMultiple(specs, engine.capacity(d)),
                (d, params) -> {
                    if (params == null) {
                        throw new BACnetProtocolException("SimpleACK to ReadPropertyMultiple");
                    }
                    return PropertyCodec.decodeReadPropertyMultipleAck(params, engine.decodeLimits());
                });
    }

    CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object,
                                               PropertyReference property, BACnetValue value, Priority priority) {
        return write(device, object, property, value, Objects.requireNonNull(priority, "priority"));
    }

    /** Without a priority, unless the client has a default one. */
    CompletionStage<Void> writeProperty(DeviceIdentifier device, ObjectIdentifier object,
                                               PropertyReference property, BACnetValue value) {
        return write(device, object, property, value, config.defaultWritePriority());
    }

    /** {@code priority} may be null: the request then holds none, and the device uses 16 for a commandable property. */
    private CompletionStage<Void> write(DeviceIdentifier device, ObjectIdentifier object, PropertyReference property,
                                        BACnetValue value, Priority priority) {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(value, "value");
        return engine.request(device, ServiceChoice.WRITE_PROPERTY,
                d -> PropertyCodec.encodeWriteProperty(object, property, value, priority, engine.capacity(d)),
                RequestEngine.simpleAck(null));
    }

    CompletionStage<Void> writePropertyMultiple(DeviceIdentifier device,
                                                       List<WriteAccessSpecification> specifications) {
        List<WriteAccessSpecification> specs = List.copyOf(specifications);
        if (specs.isEmpty()) {
            throw new IllegalArgumentException("at least one specification");
        }
        return engine.request(device, ServiceChoice.WRITE_PROPERTY_MULTIPLE,
                d -> PropertyCodec.encodeWritePropertyMultiple(specs, config.defaultWritePriority(), engine.capacity(d)),
                RequestEngine.simpleAck(null));
    }

    CompletionStage<ReadRangeResult> readRange(DeviceIdentifier device, ObjectIdentifier object,
                                                      PropertyReference property, RangeSpec range) {
        Objects.requireNonNull(object, "object");
        Objects.requireNonNull(property, "property");
        Objects.requireNonNull(range, "range");
        return engine.request(device, ServiceChoice.READ_RANGE,
                d -> RangeCodec.encodeReadRange(object, property, range, engine.capacity(d)),
                RequestEngine.complexAck("ReadRange", (d, params) -> {
                    ReadRangeResult r = RangeCodec.decodeReadRangeAck(params, engine.decodeLimits());
                    if (!r.object().equals(object) || !r.property().equals(property)) {
                        throw new BACnetProtocolException("ReadRange-ACK does not echo the request");
                    }
                    return r;
                }));
    }
}
