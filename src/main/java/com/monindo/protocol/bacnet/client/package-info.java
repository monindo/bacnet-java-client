/**
 * The BACnet client: {@link com.monindo.protocol.bacnet.client.BACnetClient} and the types of its operations.
 *
 * <p>Start with {@link com.monindo.protocol.bacnet.client.BACnetClient}: its description shows how to make a client,
 * lists the operations, and gives the rules for failures and threads.
 *
 * <table class="striped">
 *   <caption>Types of the package</caption>
 *   <thead>
 *     <tr><th scope="col">Type</th><th scope="col">Use</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.BACnetClient},
 *         {@link com.monindo.protocol.bacnet.client.ClientLimits}</th>
 *         <td>the client, its options and its limits</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.Blocking}</th>
 *         <td>waits for the result of an operation</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.DiscoveredDevice},
 *         {@link com.monindo.protocol.bacnet.client.ObjectLocation}</th>
 *         <td>the answers to Who-Is and Who-Has</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.MonitorOptions},
 *         {@link com.monindo.protocol.bacnet.client.ValueUpdate}</th>
 *         <td>follow a value with COV, or with reads at intervals</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.CovOptions},
 *         {@link com.monindo.protocol.bacnet.client.CovNotification}</th>
 *         <td>COV subscriptions and their notifications</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.EventNotification},
 *         {@link com.monindo.protocol.bacnet.client.ReceivedMessage}</th>
 *         <td>what devices send on their own</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.OverflowPolicy}</th>
 *         <td>what happens when a subscriber is too slow</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.StatisticsSnapshot},
 *         {@link com.monindo.protocol.bacnet.client.ClientState}</th>
 *         <td>the counters and the state of a client</td></tr>
 *     <tr><th scope="row">{@link com.monindo.protocol.bacnet.client.EdeCollector}</th>
 *         <td>makes the EDE set of a device (layout 2.3) from what the device answers</td></tr>
 *   </tbody>
 * </table>
 */
package com.monindo.protocol.bacnet.client;
