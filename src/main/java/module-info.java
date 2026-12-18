/**
 * A BACnet client: it finds devices, reads and writes their properties, follows their values, and receives their
 * alarms and events. It runs on BACnet/IP, BACnet/IPv6 and BACnet/SC.
 *
 * {@snippet id=quick-start :
 * try (BACnetClient client = BACnetClient.builder()
 *         .bindAddress(InetAddress.getByName("192.0.2.20"))   // the interface on the BACnet network
 *         .build()) {
 *     client.connect();
 *     DeviceIdentifier device = DeviceIdentifier.of(1001);
 *     ObjectIdentifier sensor = ObjectIdentifier.of(ObjectType.ANALOG_INPUT, 3);
 *
 *     BACnetValue value = Blocking.await(
 *             client.readProperty(device, sensor, PropertyIdentifier.PRESENT_VALUE), Duration.ofSeconds(10));
 * }
 * }
 *
 * <p>Start with {@link com.monindo.protocol.bacnet.client.BACnetClient}. The module requires the module
 * {@code com.monindo.protocol.bacnet.common} transitively: it gives the identifiers, the values, the failures and the
 * node that a client shares with a server.
 *
 * <h2>Rules for all types</h2>
 * <ul>
 *   <li>Each operation of the client is asynchronous, and completes in a bounded time.</li>
 *   <li>An argument that is {@code null} or out of range throws an exception at once. Each other failure fails the
 *       stage with a subclass of the checked {@code BACnetException}.</li>
 *   <li>The client and the values are thread-safe. A builder is not.</li>
 *   <li>The client sends nothing that the application did not ask for, except the answers that each BACnet device
 *       must give when it has a Device identity.</li>
 * </ul>
 *
 * @spec https://bacnet.org/ ANSI/ASHRAE Standard 135-2020, BACnet: A Data Communication Protocol for Building
 *       Automation and Control Networks
 */
module com.monindo.protocol.bacnet.client {
    requires transitive com.monindo.protocol.bacnet.common;

    exports com.monindo.protocol.bacnet.client;
}
