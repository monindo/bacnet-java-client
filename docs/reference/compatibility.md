# Compatibility

The third-party BACnet servers that bacnet-java-client 0.2.1 was tested against, on 2026-12-28.

## Test conditions

- Each server runs unmodified, in a container, on an isolated network. The client runs in another container.
- The servers are software implementations. No physical device was tested.
- A test is one complete exchange. Its checks look at the result and, where it matters, at the frames on the wire.
- A test is not counted when the server cannot run it, for example when the server has no Trend Log object.

Result of the run: 856 tests. 827 pass. 29 meet a known deviation of the server, which the notes describe. None fail.

## Application services

| Server | Tests passed | Discovery | Read | Write | COV | Alarms and events | Files and trend logs | Create and delete objects | Device management | Segmentation | Timeouts, retries, helpers | Schedules |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| bacnet-stack 1.8.0-rc4 | 147 of 147 | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes |
| bacnet-stack 1.8.0-rc4, built with segmentation | 137 of 137 | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | – |
| bacnet-stack 1.8.0-rc4 on BACnet/SC, through a hub | 112 of 113 | Yes | Partial (1) | Yes | Yes | Yes | Yes | Yes | Yes | – | Yes | – |
| BACnet4J 7.0.0-SNAPSHOT (2) | 146 of 153 | Yes | Yes | Partial (3) | Yes | Yes | Partial (4) | Yes | Partial (5) | Yes | Partial (6) | Partial (7) |
| sme-bacnet-sim 0.8.1, built on BACpypes3 (8) | 142 of 151 | Yes | Partial (9) | Partial (10) | Yes | Yes | Partial (11) | Yes | Yes | Partial (12) | Yes | – |
| @bacnet-js/device 0.8.0 | 34 of 39 | Yes | Partial (9) | Yes | Partial (13) | – | – | – | – | Partial (14) | Yes | – |

1. Over BACnet/SC this server announces a maximum APDU of 480 octets and no segmentation. A ReadPropertyMultiple of
   all the Device properties does not fit, so the server aborts it.
2. BACnet4J is a library, not a server program. It runs through a small test program that uses only its public API.
   This row is weaker evidence than the others. For some refused requests, BACnet4J sends its error with service
   number 127 (0x7F) instead of the number of the request. The client ignores such an answer, so the request ends in
   a timeout, and the client reports a `SERVICE_MISMATCH` event.
3. BACnet4J accepts a write to Object_Identifier. For a failed write in WritePropertyMultiple, it reports another
   error class.
4. For an AtomicReadFile that starts after the end of the file, BACnet4J reports another error class.
5. The test server has no warm start, so BACnet4J refuses it. It sends that error with service number 127, so the
   client sends the request again, and then reports a timeout.
6. The export to an EDE file leaves the settable field of an input empty. The input has no Priority_Array, and
   BACnet4J answers a read of an element of it with another error code.
7. BACnet4J refuses a write of one day of a weekly schedule, which the standard allows. For a write of an eighth
   day, it sends its error with service number 127, so the client reports a timeout.
8. The device is behind the virtual router of the simulator, so every request goes through a router.
9. A ReadProperty of the wildcard Device instance 4194303 gets "unknown object". The server does not answer as
   itself.
10. The server accepts a write to the Present_Value of an input that is in service, and a write to
    Object_Identifier. It does not check the range of a multi-state value. It rejects a value of the wrong datatype
    instead of answering with an error. After a failed WritePropertyMultiple, an earlier write of the same request
    is not in effect.
11. A ReadRange of a property that is not a list gets the expected error code with another error class.
12. When a request has more segments than the client accepts, the server aborts with another reason.
13. The server sends no initial notification after SubscribeCOV. Notifications follow the changes of the value. A
    subscription to an object without COV support gets another error code.
14. The test needs an answer longer than 480 octets. The answers of this small device are shorter, so the test
    condition does not occur.

## Networks

| Setup | Third-party equipment | Tests passed |
|---|---|---|
| Device on another network, through a router | BACpypes3 router, bacnet-stack 1.8.0-rc4 device | 7 of 7 |
| Device on another network, through a router | bacnet-stack 1.8.0-rc4 router and device | 6 of 7 (15) |
| Client registered as a foreign device | bacnet-stack 1.8.0-rc4 BBMD | 10 of 10 |
| Client registered as a foreign device | BACnet4J BBMD | 9 of 10 (16) |
| BBMD behind NAT | bacnet-stack 1.8.0-rc4 BBMD | 6 of 7 (17) |
| Client behind NAT, registered as a foreign device | bacnet-stack 1.8.0-rc4 BBMD | 7 of 7 |
| Client behind NAT, registered as a foreign device | BACnet4J BBMD | 7 of 7 |
| Client behind NAT, no port forward | bacnet-stack 1.8.0-rc4 BBMD | 4 of 4 |
| Client behind NAT, no port forward | BACnet4J BBMD | 4 of 4 |
| BACnet/IPv6 | bacnet-stack 1.8.0-rc4 | 7 of 7 |
| BACnet/IPv6 | BACnet4J | 6 of 6 |
| BACnet/IPv6, client registered as a foreign device | BACpypes3 BBMD, bacnet-stack 1.8.0-rc4 device | 4 of 4 |
| Client on BACnet/IPv6, device on BACnet/IPv4 | bacnet-stack 1.8.0-rc4 router and device | 7 of 7 |
| Client on BACnet/IPv6, device on BACnet/IPv4 | bacnet-stack 1.8.0-rc4 router, BACnet4J device | 7 of 7 |
| Client on BACnet/IPv4, device on BACnet/IPv6 | bacnet-stack 1.8.0-rc4 router and device | 7 of 7 |
| Client on BACnet/IPv4, device on BACnet/IPv6 | bacnet-stack 1.8.0-rc4 router, BACnet4J device | 3 of 7 (18) |
| BACnet/IPv6 through two routers | bacnet-stack 1.8.0-rc4 routers and device | 7 of 7 |
| Who-Am-I from a device without identity, You-Are from the client | bacnet-stack 1.8.0-rc4 | 1 of 1 |

15. The bacnet-stack router answers What-Is-Network-Number with a Network-Number-Is that has no number.
16. The BACnet4J BBMD accepts Write-Broadcast-Distribution-Table. The client expected a refusal.
17. The bacnet-stack BBMD behind NAT forwards the broadcast of another private device to the foreign device. It does
    not keep that broadcast inside the private network.
18. On BACnet/IPv6, BACnet4J addresses its answer to a routed request to the requester, not to the router. The
    router cannot forward it, so no answer arrives.

## Legend

| Value | Meaning |
|---|---|
| Yes | Every test of this area passes |
| Partial | Some tests pass; the note gives the deviation of the server |
| – | The server does not offer it, or it was not tested |
| n of m | Tests passed, of the tests that the server can run |

These projects are independent of this one. The versions are the tested ones.
