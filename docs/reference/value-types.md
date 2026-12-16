# Value types reference

The client uses the types of the package `com.monindo.protocol.bacnet` (module bacnet-java-common). This page lists the
types that appear in the client API. All of them are immutable; arrays are copied in and out.

## Identifiers

| Type | Make it with | Notes |
|---|---|---|
| `DeviceIdentifier` | `DeviceIdentifier.of(int instance)` | instance 0..4194303; `objectIdentifier()` gives the Device object |
| `ObjectIdentifier` | `ObjectIdentifier.of(ObjectType, int instance)` | instance 0..4194303 (`MAX_INSTANCE`; also `WILDCARD_INSTANCE`) |
| `ObjectType` | constants, for example `ObjectType.ANALOG_VALUE` | open enumeration: proprietary values are allowed |
| `PropertyIdentifier` | constants, for example `PropertyIdentifier.PRESENT_VALUE` | open enumeration; special identifiers `ALL`, `REQUIRED`, `OPTIONAL` for ReadPropertyMultiple |
| `PropertyReference` | `PropertyReference.of(property)`, `PropertyReference.of(property, index)` | `index` 0..4294967295; 0 is the array size |
| `Priority` | `Priority.of(int level)` | 1..16; `Priority.LOWEST` is 16 |

## Addresses

| Factory | Address |
|---|---|
| `BACnetAddress.ip(InetAddress, int port)`, `BACnetAddress.ip(InetSocketAddress)` | a device on BACnet/IP |
| `BACnetAddress.remote(InetSocketAddress router, int network, byte[] mac)` | a device behind a BACnet router |
| `BACnetAddress.remote(BACnetAddress router, int network, byte[] mac)` | a device behind a router reached by another address type |
| `BACnetAddress.sc(byte[] vmac)` | a BACnet/SC node (6-octet VMAC) |

`BACnetAddress.DEFAULT_PORT` is 47808.

## Values: `BACnetValue`

`BACnetValue` is a sealed interface. Use a `switch` with patterns on it.

| Variant | Application tag | Java content |
|---|---|---|
| `Null` (`Null.INSTANCE`) | Null | none |
| `Bool` | Boolean | `boolean value()` |
| `Unsigned` | Unsigned Integer | `long value()` |
| `Signed` | Signed Integer | `long value()` |
| `Real` | Real | `float value()` |
| `DoubleValue` | Double | `double value()` |
| `OctetString` | Octet String | `byte[] octets()` (copy), `length()` |
| `CharacterString` | Character String | `text()`, `charset()`; `CharacterString.of(String)` makes UTF-8 |
| `BitString` | Bit String | `get(int)`, `length()`, `bits()` |
| `Enumerated` | Enumerated | `long value()` |
| `Date` | Date | `year`, `month`, `day`, `dayOfWeek`; `Date.UNSPECIFIED` (-1) for a wildcard field |
| `Time` | Time | `hour`, `minute`, `second`, `hundredths`; `Time.UNSPECIFIED` (-1) |
| `ObjectId` | Object Identifier | `ObjectIdentifier value()` |
| `Context` | context-tagged primitive | tag number and raw content |
| `Constructed` | context-tagged constructed value | `tagNumber()`, `values()` |
| `ValueList` | a whole array or list | `values()` |

## Request structures

| Type | Make it with | Use |
|---|---|---|
| `ReadAccessSpecification` | `of(ObjectIdentifier, PropertyIdentifier...)`, `of(ObjectIdentifier, PropertyReference...)` | ReadPropertyMultiple |
| `WriteAccessSpecification` | `of(ObjectIdentifier, PropertyValue...)` | WritePropertyMultiple |
| `PropertyValue` | `PropertyValue.of(reference, value)`, `new PropertyValue(reference, value, priority)` | a value with an optional priority (`optionalPriority()`) |
| `RangeSpec` | `RangeSpec.all()`, `new ByPosition(index, count)`, `new BySequenceNumber(seq, count)`, `new ByTime(date, time, count)` | ReadRange; `count` -32768..32767, not 0 |
| `EnrollmentFilter` | `EnrollmentFilter.all().with...(...)` | GetEnrollmentSummary |
| `TimeStamp` | `new TimeStamp.OfTime(time)`, `new OfSequenceNumber(n)`, `new OfDateTime(date, time)` | AcknowledgeAlarm |
| `CommunicationState` | `ENABLED`, `DISABLED`, `INITIATION_DISABLED` | DeviceCommunicationControl |
| `ReinitializedState` | `COLDSTART`, `WARMSTART`, `START_BACKUP`, `END_BACKUP`, `START_RESTORE`, `END_RESTORE`, `ABORT_RESTORE`, `ACTIVATE_CHANGES` | ReinitializeDevice |

## Results

| Type | Components |
|---|---|
| `PropertyResult` | `object`, `reference`, `value` (`Optional<BACnetValue>`), `error` (`Optional<BACnetError>`), `isSuccess()` |
| `ReadRangeResult` | `object`, `property`, `firstItem`, `lastItem`, `moreItems`, `itemCount`, `itemData` (decoded elements), `firstSequenceNumber` (`OptionalLong`) |
| `FileStreamResult` | `endOfFile`, `startPosition`, `data` (`OctetString`) |
| `FileRecordResult` | `endOfFile`, `startRecord`, `records` (`List<OctetString>`) |
| `EventInformation` | `summaries` (`List<EventSummary>`), `moreEvents` |
| `EventSummary` | `object`, `eventState`, `acknowledgedTransitions`, `eventTimeStamps`, `notifyType`, `eventEnable`, `eventPriorities` |
| `EventTransitions` | `toOffnormal`, `toFault`, `toNormal` |
| `AlarmSummary` | `object`, `alarmState`, `acknowledgedTransitions` |
| `EnrollmentSummary` | `object`, `eventType`, `eventState`, `priority`, `notificationClass` (`OptionalLong`) |
| `BACnetError` | `errorClass` (`ErrorClass`), `errorCode` (`ErrorCode`) |
