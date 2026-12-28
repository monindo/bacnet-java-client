# Changelog

The changes in each released version of this library, the most recent first. Each version also has a release page on
GitHub, with how to get the files and how to verify them.

## 0.2.1 - 2026-12-28

- A write without a priority is now sent without one. Before, the client sent priority 16, which some devices refuse for
  an object that is not commandable.
- For a commandable property, a device uses priority 16 when the write gives none. The effect of such a write does not
  change.
- `defaultWritePriority` now has no default. When you set it, the client sends it with each write that gives no priority.
- Breaking, with bacnet-common 0.2.1: a record of a Trend Log Multiple has one entry for each member, in
  `LogData.OfLogData.values()`. Before, `value()` gave one entry only.
- Security: with bacnet-common 0.2.1, a confirmed request that arrives in a broadcast gets no answer. `datagramsDropped`
  counts it.
- The client now waits four segment timeouts for the next segment of an answer: 12 seconds by default, before 3 seconds.
  The answer of a slow device is no longer lost.
- Security: a burst of negative Segment-ACKs, also from a forged address, no longer ends a segmented request.
- A ReadPropertyMultiple answer is now read when an object in it has no list of results.
- On a node that a client and a server share, the server can now also take and answer event notifications.
- The guide `docs/how-to/read-trend-logs.md` shows how to read a Trend Log Multiple. The guide
  `docs/how-to/handle-alarms-and-events.md` explains alerts and notification forwarders.
- On the compatibility page, 827 of 856 tests pass, and 29 meet a known deviation of the server. One more test passes than
  for version 0.2.0: BACnet4J accepts a write without a priority where it refused priority 16.
- The issue form now takes anomaly reports only. Send a report of `bacnet probe` by e-mail to dev@monindo.com.

## 0.2.0 - 2026-12-24

- A request now ends with an error when an unexpected exception occurs while the client prepares it or reads the answer.
  Before, its stage could stay open.
- A subscriber that subscribes while the client closes now always gets the end of the stream.
- COV: after a new connection, a subscription keeps one renewal timer. Before, a late failure could add a second timer,
  and both renewed the subscription.
- A client with a Device identity now reports the library version as its firmware and software version. Before, it
  always reported `0.1.0`.
- Security: with bacnet-common 0.2.0, a BACnet/SC hub or peer that does not read no longer blocks the other requests of
  the client.
- With bacnet-common 0.2.0, an interrupted thread that sends a request no longer closes the UDP socket.
- The compatibility page has new results of 2026-12-24, with version 0.2.0. Of 856 tests, 826 pass, and 30 meet a known
  deviation of the server.
- The compatibility page has a new column for schedules, and new notes about BACnet4J.
- The pages of `docs/bacnet/` are now in `docs/how-to/`, `docs/reference/` and `docs/explanation/`. Links to the old
  paths no longer work.
- The Spring guide is now `docs/how-to/use-in-spring.md`. The security model is now `docs/explanation/security.md`.

## 0.1.4 - 2026-12-21

- Breaking: `EdeCollector.collect(..)` now returns a `CompletionStage<EdeSet>`, not a list of points. Write the set
  with `Ede.writeSet(..)` of bacnet-common.
- The set has the state texts of the binary and multi-state objects. Objects with the same texts share one row of the
  state-text file.
- The set also lists the units and the object types that the points use. Its header has the name of the Device object
  and the date of the collection.
- The present-value default now comes from Relinquish_Default, for an object with a Priority_Array.
- Settable is `Y` for an object with a Priority_Array. It is `N` for the Device object and for an object that is not
  a value object, such as an input.
- Supports COV is `N` for every point when the device does not execute SubscribeCOV. An empty settable or supports-COV
  field means that the device does not tell.
- Each batch now asks for at most 384 properties (before: 288). Keep `maxBatchReferences` at 384 or more.
- The how-to `docs/how-to/export-a-device-to-ede.md` now writes the four files of a set, and gives the source of each
  column.
- The library is now in the Maven repository https://maven.monindo.com. The README, for Maven and Gradle, and the first
  tutorial show how to add it.
- The README links to the API documentation and the SBOM in the Maven repository. The API documentation links to the
  API documentation of bacnet-common there.
- The README has a new section "SBOM and signatures", with the fingerprint of the release key.
- The issue form "Protocol anomaly" also takes a probe report of a device, from the command `bacnet probe`.
- Security: the GitHub workflow `central` is removed, so GitHub records no build provenance of the jars.

## 0.1.3 - 2026-12-18

- New builder setting `anomalyReports(boolean)`, off by default. The client logs one line for each frame that it
  cannot decode, and for each answer that does not belong to its request.
- Each report has a link to the issue form of this repository. The client sends nothing. With `node(..)`, set it on
  the node: the client builder refuses it.
- When an answer does not decode, the message of the `BACnetProtocolException` ends with the id of its report. The
  detail of the diagnostic event also does.
- When the client knows the device, the report holds its device instance, vendor number, maximum APDU and
  segmentation.
- Security: a report holds the frame without passwords, keys, most string contents and IP addresses. A report of an
  exception in a decoder has no issue link: send it privately.
- New page `docs/how-to/report-a-protocol-anomaly.md` and new issue form "Protocol anomaly".
- A client on a node that routes to a virtual network, without a server, receives the `ROUTING_DISCARD` events of
  that node.
- The API documentation gives the lifecycle, defaults, ranges, failures and threads of each public type. Its examples
  are tested. It links to the API documentation of bacnet-common.
- The README and the first tutorial show the dependency from Maven Central, for Maven and Gradle.
- The build checks the API documentation. A broken link, tag or example fails the build.
- New file `CHANGELOG.md` with the changes of each version. The README links to it.

## 0.1.2 - 2026-12-16

- No change to the code.
- First release on Maven Central.
- Security: each file on Maven Central has a PGP signature, and the jars have a build provenance.
- The pom has the URL of this repository and the developer.
- New GitHub workflow `central` (`.github/workflows/central.yml`). It builds and tests each published release.

## 0.1.1 - 2026-12-16

- No change to the code.
- New page `docs/reference/compatibility.md`: the third-party BACnet servers that the client was tested against, by
  service area and by network setup. 805 tests: 779 pass, 26 meet a known deviation of the server, none fail.
- `LICENSE` contains only the AGPL-3.0 text, so that GitHub identifies the licence. The copyright line stays in
  `NOTICE`.
- The jars that you build contain `LICENSE` and `NOTICE` in `META-INF`.
- The README has a new structure and links to the other Monindo protocol libraries.
- The documentation names the repositories (`bacnet-java-common`, `bacnet-java-client`, `bacnet-java-server`). The Maven
  coordinates do not change.

## 0.1.0 - 2026-12-15

- First public release.
- BACnet/IP (IPv4), BACnet/IPv6 and BACnet/SC. Devices behind a BACnet router are reached through it.
- Discovery of devices, objects and routers.
- Read and write of properties, one or many at a time, with array indexes and write priorities.
- COV subscriptions with renewal and back-pressure, and polling for devices that refuse the subscription.
- Alarms and events, trend logs, files, object creation and deletion.
- Device control, time synchronization and management of BBMD tables.
- Export of a device to an EDE point list.
- Security: every queue, cache, buffer and decoder has a limit.
