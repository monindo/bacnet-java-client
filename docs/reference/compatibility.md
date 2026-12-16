# Compatibility

The third-party BACnet servers that bacnet-java-client 0.1.0 was tested against, on 2026-12-15.

## Test conditions

- Each server runs unmodified, in a container, on an isolated network. The client runs in another container.
- The servers are software implementations. No physical device was tested.
- A test is one complete exchange. Its checks look at the result and, where it matters, at the frames on the wire.
- A test is not counted when the server cannot run it, for example when the server has no Trend Log object.

Result of the run: 805 tests. 779 pass. 26 meet a known deviation of the server, which the notes describe. None fail.

## Application services

| Server | Tests passed | Discovery | Read | Write | COV | Alarms and events | Files and trend logs | Create and delete objects | Device management | Segmentation | Timeouts, retries, helpers |
|---|---|---|---|---|---|---|---|---|---|---|---|
| bacnet-stack 1.8.0-rc4 | 133 of 133 | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes |
| bacnet-stack 1.8.0-rc4, built with segmentation | 132 of 132 | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes |
| bacnet-stack 1.8.0-rc4 on BACnet/SC, through a hub | 107 of 108 | Yes | Partial (1) | Yes | Yes | Yes | Yes | Yes | Yes | – | Yes |
| BACnet4J 7.0.0-SNAPSHOT (2) | 131 of 135 | Yes | Yes | Partial (3) | Yes | Yes | Partial (4) | – | Yes | Yes | Yes |
| sme-bacnet-sim 0.8.1, built on BACpypes3 (5) | 135 of 144 | Yes | Partial (6) | Partial (7) | Yes | Yes | Partial (8) | Yes | Yes | Partial (9) | Yes |
| @bacnet-js/device 0.8.0 | 32 of 37 | Yes | Partial (6) | Yes | Partial (10) | – | – | – | – | Partial (11) | Yes |

1. Over BACnet/SC this server announces a maximum APDU of 480 octets and no segmentation. A ReadPropertyMultiple of
   all the Device properties does not fit, so the server aborts it.
2. BACnet4J is a library, not a server program. It runs through a small test program that uses only its public API.
   This row is weaker evidence than the others.
3. BACnet4J accepts a write to Object_Identifier. For a failed write in WritePropertyMultiple, it reports another
   error class. One test object of the test program is not writable: that limit is in the test program, not in
   BACnet4J.
4. For an AtomicReadFile that starts after the end of the file, BACnet4J reports another error class.
5. The device is behind the virtual router of the simulator, so every request goes through a router.
6. A ReadProperty of the wildcard Device instance 4194303 gets "unknown object". The server does not answer as
   itself.
7. The server accepts a write to the Present_Value of an input that is in service, and a write to
   Object_Identifier. It does not check the range of a multi-state value. It rejects a value of the wrong datatype
   instead of answering with an error. After a failed WritePropertyMultiple, an earlier write of the same request is
   not in effect.
8. A ReadRange of a property that is not a list gets the expected error code with another error class.
9. When a request has more segments than the client accepts, the server aborts with another reason.
10. The server sends no initial notification after SubscribeCOV. Notifications follow the changes of the value. A
    subscription to an object without COV support gets another error code.
11. The test needs an answer longer than 480 octets. The answers of this small device are shorter, so the test
    condition does not occur.

## Networks

| Setup | Third-party equipment | Tests passed |
|---|---|---|
| Device on another network, through a router | BACpypes3 router, bacnet-stack 1.8.0-rc4 device | 7 of 7 |
| Device on another network, through a router | bacnet-stack 1.8.0-rc4 router and device | 6 of 7 (12) |
| Client registered as a foreign device | bacnet-stack 1.8.0-rc4 BBMD | 10 of 10 |
| Client registered as a foreign device | BACnet4J BBMD | 9 of 10 (13) |
| BBMD behind NAT | bacnet-stack 1.8.0-rc4 BBMD | 6 of 7 (14) |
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
| Client on BACnet/IPv4, device on BACnet/IPv6 | bacnet-stack 1.8.0-rc4 router, BACnet4J device | 3 of 7 (15) |
| BACnet/IPv6 through two routers | bacnet-stack 1.8.0-rc4 routers and device | 7 of 7 |
| Who-Am-I from a device without identity, You-Are from the client | bacnet-stack 1.8.0-rc4 | 1 of 1 |

12. The bacnet-stack router answers What-Is-Network-Number with a Network-Number-Is that has no number.
13. The BACnet4J BBMD accepts Write-Broadcast-Distribution-Table. The client expected a refusal.
14. The bacnet-stack BBMD behind NAT forwards the broadcast of another private device to the foreign device. It does
    not keep that broadcast inside the private network.
15. On BACnet/IPv6, BACnet4J addresses its answer to a routed request to the requester, not to the router. The router
    cannot forward it, so no answer arrives.

## Legend

| Value | Meaning |
|---|---|
| Yes | Every test of this area passes |
| Partial | Some tests pass; the note gives the deviation of the server |
| – | The server does not offer it, or it was not tested |
| n of m | Tests passed, of the tests that the server can run |

These projects are independent of this one. The versions are the tested ones.
