# How to control and restart devices

Use this guide to stop or resume the communication of a device (DeviceCommunicationControl) and to restart a device
(ReinitializeDevice). The library sends these requests only when your application calls them.

> **Caution:** these services stop or restart a device. A device that you disable without a duration stays silent
> until an `ENABLED` request reaches it. Use them only with the agreement of the site operator.

## Get the password

Most devices need a password for these services. Keep it in a secret store, and give it to the client as a
`char[]`, never as a `String`. The password has 1..20 characters. BACnet sends it in clear text.

## Disable the communication for a time

```java
char[] password = vault.devicePassword(device);
try {
    client.deviceCommunicationControl(device, CommunicationState.INITIATION_DISABLED, Duration.ofMinutes(30),
            password).toCompletableFuture().join();
} finally {
    Arrays.fill(password, '\0');
}
```

1. Get the password from your secret store.
2. Call `deviceCommunicationControl` with the state, the duration and the password.
3. Clear the array in a `finally` block. The client copies the array and clears its own copy, but your array stays
   yours to clear.

The states are:

| State | Effect in the device |
|---|---|
| `INITIATION_DISABLED` | the device answers requests but does not start messages (no I-Am, no notifications) |
| `DISABLED` | the device does not communicate; deprecated from protocol revision 20, a newer device refuses it |
| `ENABLED` | normal communication |

The duration is 1..65535 whole minutes, or `null` for "until enabled again". With `ENABLED`, the duration must be
`null`.

## Enable the communication again

```java
client.deviceCommunicationControl(device, CommunicationState.ENABLED, null, password)
        .toCompletableFuture().join();
```

For a device without a password, use the short form: `deviceCommunicationControl(device, CommunicationState.ENABLED)`.

## Restart a device

```java
char[] password = vault.devicePassword(device);
try {
    client.reinitializeDevice(device, ReinitializedState.WARMSTART, password).toCompletableFuture().join();
} finally {
    Arrays.fill(password, '\0');
}
```

The stage completes when the device acknowledges, before it restarts. Wait before you send the next request: the
device does not answer while it restarts.

`ReinitializedState` also has `COLDSTART`, and the backup and restore states (`START_BACKUP`, `END_BACKUP`,
`START_RESTORE`, `END_RESTORE`, `ABORT_RESTORE`) and `ACTIVATE_CHANGES`.

## Handle a wrong password

A wrong password fails the stage with a `BACnetErrorException`. Its error is security / password-failure. The
password does not appear in the exception or in a diagnostic event.

## Related

- [Security model](../explanation/security-model.md#passwords)
