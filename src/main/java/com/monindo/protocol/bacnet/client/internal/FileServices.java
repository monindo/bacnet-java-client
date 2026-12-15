package com.monindo.protocol.bacnet.client.internal;

import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.DeviceIdentifier;
import com.monindo.protocol.bacnet.FileRecordResult;
import com.monindo.protocol.bacnet.FileStreamResult;
import com.monindo.protocol.bacnet.ObjectIdentifier;
import com.monindo.protocol.bacnet.ObjectType;
import com.monindo.protocol.bacnet.apdu.FileCodec;
import com.monindo.protocol.bacnet.apdu.ServiceChoice;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * AtomicReadFile and AtomicWriteFile, stream and record access.
 */
final class FileServices {

    private final RequestEngine engine;

    FileServices(RequestEngine engine) {
        this.engine = engine;
    }

    private static void checkFile(ObjectIdentifier file) {
        Objects.requireNonNull(file, "file");
        if (!ObjectType.FILE.equals(file.type())) {
            throw new IllegalArgumentException("not a File object: " + file);
        }
    }

    CompletionStage<FileStreamResult> atomicReadFile(DeviceIdentifier device, ObjectIdentifier file,
                                                            long startPosition, long count) {
        checkFile(file);
        RequestEngine.checkRange(startPosition, 0, Long.MAX_VALUE, "start position");
        RequestEngine.checkRange(count, 0, RequestEngine.UNSIGNED32_MAX, "octet count");
        return engine.request(device, ServiceChoice.ATOMIC_READ_FILE,
                d -> FileCodec.encodeAtomicReadFileStream(file, startPosition, count, engine.capacity(d)),
                RequestEngine.complexAck("AtomicReadFile",
                        (d, params) -> FileCodec.decodeAtomicReadFileStreamAck(params, engine.decodeLimits())));
    }

    CompletionStage<FileRecordResult> atomicReadFileRecords(DeviceIdentifier device, ObjectIdentifier file,
                                                                   long startRecord, long count) {
        checkFile(file);
        RequestEngine.checkRange(startRecord, 0, Long.MAX_VALUE, "start record");
        RequestEngine.checkRange(count, 0, RequestEngine.UNSIGNED32_MAX, "record count");
        return engine.request(device, ServiceChoice.ATOMIC_READ_FILE,
                d -> FileCodec.encodeAtomicReadFileRecords(file, startRecord, count, engine.capacity(d)),
                RequestEngine.complexAck("AtomicReadFile",
                        (d, params) -> FileCodec.decodeAtomicReadFileRecordAck(params, engine.decodeLimits())));
    }

    CompletionStage<Long> atomicWriteFile(DeviceIdentifier device, ObjectIdentifier file, long startPosition,
                                                 byte[] data) {
        checkFile(file);
        RequestEngine.checkRange(startPosition, -1, Long.MAX_VALUE, "start position");
        BACnetValue.OctetString octets = new BACnetValue.OctetString(data);
        return engine.request(device, ServiceChoice.ATOMIC_WRITE_FILE,
                d -> FileCodec.encodeAtomicWriteFileStream(file, startPosition, octets, engine.capacity(d)),
                RequestEngine.complexAck("AtomicWriteFile",
                        (d, params) -> FileCodec.decodeAtomicWriteFileAck(params, true, engine.decodeLimits())));
    }

    CompletionStage<Long> atomicWriteFileRecords(DeviceIdentifier device, ObjectIdentifier file,
                                                        long startRecord, List<byte[]> records) {
        checkFile(file);
        RequestEngine.checkRange(startRecord, -1, Long.MAX_VALUE, "start record");
        List<BACnetValue.OctetString> copies = records.stream().map(BACnetValue.OctetString::new).toList();
        if (copies.isEmpty()) {
            throw new IllegalArgumentException("at least one record");
        }
        return engine.request(device, ServiceChoice.ATOMIC_WRITE_FILE,
                d -> FileCodec.encodeAtomicWriteFileRecords(file, startRecord, copies, engine.capacity(d)),
                RequestEngine.complexAck("AtomicWriteFile",
                        (d, params) -> FileCodec.decodeAtomicWriteFileAck(params, false, engine.decodeLimits())));
    }
}
