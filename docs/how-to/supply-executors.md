# How to supply your own threads

Use this guide to run the callbacks and the timers of the client on executors of your application.

By default, the client makes a receive thread, a scheduler thread and four callback threads with a queue of 10000
tasks. This is enough when your callbacks are short.

## Supply a callback executor

Supply one when your callbacks do I/O, or when many COV subscribers do work:

```java
ExecutorService callbacks = Executors.newFixedThreadPool(4);
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .callbackExecutor(callbacks)
        .anomalyReports(true)
        .build();
```

The callback executor runs the completion of each stage, the Flow signals and the diagnostic events.

With more than one thread, the client still delivers the signals of one Flow subscriber in order, as the Flow
specification requires. Signals of different subscribers can run at the same time.

Make `execute` return at once and reject work when the executor is full. Do not supply a direct executor or a
`ThreadPoolExecutor.CallerRunsPolicy`: your callbacks then run on the receive thread. For what happens to rejected
work, see [architecture and threads](../explanation/architecture-and-threads.md#when-the-callback-executor-is-full).

## Supply a scheduler

```java
ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
BACnetClient client = BACnetClient.builder()
        .bindAddress(InetAddress.getByName("192.168.10.5"))
        .scheduler(scheduler)
        .anomalyReports(true)
        .build();
```

The scheduler runs the timeouts, the retries, the COV renewals, the discovery windows and the cache sweep. These
tasks are short and do not block.

## Name the threads

```java
        .threadFactory(Thread.ofPlatform().name("bacnet-site3-", 0).daemon(true).factory())
```

The factory makes the receive thread and the threads that the client owns.

## Shut down your executors

`close()` shuts down only the executors that the client made. Shut down your own executors after `close()`:

```java
client.close();
callbacks.shutdown();
scheduler.shutdown();
```

## Related

- [Architecture and threads](../explanation/architecture-and-threads.md)
- [Spring Boot integration](../bacnet/spring-boot-integration.md)
