# How to report a protocol anomaly

A protocol anomaly is a frame from a device that the client cannot decode, or an answer that does not belong to its
request. Either the device or the client is at fault. Use this guide to log these anomalies and to send one to the
maintainers of the client, so that they can find the cause and fix the client when it is at fault.

## Turn on the reports

Set `anomalyReports(true)` on the builder:

```java
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .anomalyReports(true)
        .build();
```

The client then writes one line for each anomaly to the `System.Logger` named `com.monindo.protocol.bacnet.anomaly`,
at level `WARNING`. The client sends nothing to the network or to the maintainers.

On a [shared node](share-a-node.md), set it on the node. The client builder refuses it together with `node(..)`:

```java
BACnetNode node = BACnetNode.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .device(1234, "gateway")
        .vendor(999, "Example")
        .anomalyReports(true)
        .build();
```

## Route the lines to your log

By default, `System.Logger` writes to `java.util.logging`. If your application uses another logging framework,
install its `System.Logger` bridge. Do not filter out level `WARNING` of the logger
`com.monindo.protocol.bacnet.anomaly`.

## Find the line of an anomaly

Each line starts with `BACnet anomaly report <id>`. One line holds the whole report.

The id also appears in two other places:

- The diagnostic event of the anomaly: its detail ends with `(report <id>)`.
- The failure of a request whose answer is malformed: the message of the `BACnetProtocolException` ends with
  `(report <id>)`.

Search the log for the id to find the line.

## Read the line before you send it

The line holds the frame, the versions of the library and of Java, and the name of the operating system. When the
client discovered the device, the line also holds its device instance and its vendor number.

The client removes from the frame:

- passwords and keys,
- the contents of most character strings and octet strings, such as object names,
- the IP addresses: it writes `192.0.2.<n>` or `2001:db8::<n>` in their place.

Numbers stay in the frame, such as object identifiers and present values. Some strings stay too, for example the
strings inside structured values. If one of them must stay private, do not send the line. Do not change the line:
the maintainers check it against its hash.

The [report format](https://github.com/monindo/bacnet-java-common/blob/main/docs/bacnet/anomaly-reports.md) lists
every field and what stays in the frame.

## Open the issue

1. Search the issues of the client for the signature in the issue title, for example
   `service/MALFORMED_DATAGRAM/read-property/1376`. If an issue has it, add your line there as a comment.
2. Otherwise, open the link in the line. It opens the issue form with its title filled in.
3. Paste the whole line into the field "Anomaly report".
4. Give the vendor, the model and the firmware version of the device. The line has only the vendor number.
5. Tell what the application asked from the device, and how often the anomaly occurs.
6. Submit the issue.

## Report a possible security issue

Some lines say `possible security issue in the library` and have no issue link. Do not open a public issue for
these lines. Send the line by e-mail, as the [security policy](../../SECURITY.md) tells.

## How often a line appears

- The client writes one line for an anomaly of one vendor.
- It writes the same anomaly again at most once an hour, with the number of occurrences.
- It writes at most 10 lines in a minute.
