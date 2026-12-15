package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.PropertyValue;
import com.monindo.protocol.bacnet.apdu.ObjectManagementCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * CreateObject and DeleteObject.
 */
final class ObjectServices {

    private final RequestEngine engine;

    ObjectServices(RequestEngine engine) {
        this.engine = engine;
    }

    CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectType type,
                                                          List<PropertyValue> initialValues) {
        Objects.requireNonNull(type, "type");
        List<PropertyValue> values = List.copyOf(initialValues);
        return engine.request(device, ServiceChoice.CREATE_OBJECT,
                d -> ObjectManagementCodec.encodeCreateObject(type, values, engine.capacity(d)),
                RequestEngine.complexAck("CreateObject", (d, params) -> {
                    ObjectIdentifier created = ObjectManagementCodec.decodeCreateObjectAck(params, engine.decodeLimits());
                    if (!created.type().equals(type)) {
                        throw new BACnetProtocolException("CreateObject-ACK names an object of another type");
                    }
                    return created;
                }));
    }

    CompletionStage<ObjectIdentifier> createObject(DeviceIdentifier device, ObjectIdentifier object,
                                                          List<PropertyValue> initialValues) {
        Objects.requireNonNull(object, "object");
        List<PropertyValue> values = List.copyOf(initialValues);
        return engine.request(device, ServiceChoice.CREATE_OBJECT,
                d -> ObjectManagementCodec.encodeCreateObject(object, values, engine.capacity(d)),
                RequestEngine.complexAck("CreateObject", (d, params) -> {
                    ObjectIdentifier created = ObjectManagementCodec.decodeCreateObjectAck(params, engine.decodeLimits());
                    if (!created.equals(object)) {
                        throw new BACnetProtocolException("CreateObject-ACK names another object");
                    }
                    return created;
                }));
    }

    CompletionStage<Void> deleteObject(DeviceIdentifier device, ObjectIdentifier object) {
        Objects.requireNonNull(object, "object");
        return engine.request(device, ServiceChoice.DELETE_OBJECT, d -> ObjectManagementCodec.encodeDeleteObject(object),
                RequestEngine.simpleAck(null));
    }
}
