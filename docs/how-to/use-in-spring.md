# Use the client in a Spring application

The library has no Spring dependency. An application wires it as an ordinary bean; the code below lives in the
application, not in this repository, and is not compiled by this build.

```java
@Configuration
class BacnetConfiguration {

    @Bean(destroyMethod = "close")
    BACnetClient bacnetClient(BacnetProperties p, TaskScheduler scheduler, Executor applicationTaskExecutor)
            throws UnknownHostException, BACnetTransportException {
        BACnetClient client = BACnetClient.builder()
                .bindAddress(InetAddress.getByName(p.bindAddress()))   // required: no default
                .port(p.port())
                .apduTimeout(p.apduTimeout())
                .retries(p.retries())
                .callbackExecutor(applicationTaskExecutor)            // application-owned: not shut down by close()
                .diagnosticListener(event -> log(event))               // bridge to SLF4J / Micrometer here
                .anomalyReports(true)
                .build();
        client.connect();
        return client;
    }
}
```

Recommendations:

- Keep `bindAddress` in configuration, per site; refuse to start when it is missing rather than binding every
  interface.
- Supply the application's executor if callbacks may do I/O; the library's own four callback threads share a
  bounded queue (10000). Use a task executor that rejects when full; never one that runs the task on the caller.
- Expose `statistics()` as gauges (Micrometer) and map `DiagnosticEvent.Kind.securityRelevant()` events to a security
  log.
- Do not call blocking `join()` inside a COV `onNext`: it runs on the callback executor.
- If your application is synchronous, call `readPropertyMultiple(...).toCompletableFuture().get(timeout)` from its own
  thread.
