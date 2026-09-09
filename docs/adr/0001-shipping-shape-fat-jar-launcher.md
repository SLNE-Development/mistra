# ADR-0001: mistra ships as a fat-jar server launcher

- Status: Accepted
- Date: 2026-09-10

## Context

Minestom is a library, not a server. Something must own `main()`, call
`MinecraftServer.init(auth)` and `start(host, port)`, and decide when plugins run
relative to those two calls. mistra could be an embeddable library the user calls
from their own `main()`, a runnable launcher, or both.

## Decision

mistra is a **runnable fat jar**. `java -jar mistra.jar` boots Minestom, scans
`./plugins`, and loads what it finds. Minestom is bundled. Plugins compile against
a published `mistra-api` artifact and never depend on `mistra-server`.

```
mistra.jar          runnable, bundles Minestom + loader
  ./plugins/
    my-plugin.jar   compiled against mistra-api
  ./server.yml
```

## Consequences

- mistra owns the whole boot sequence, so it can guarantee where each lifecycle
  hook lands relative to `init()` and `start()`. See [ADR-0006](0006-plugin-lifecycle-hooks.md).
- The app classloader that loads `mistra.jar` is the JVM parent of every plugin
  classloader, so Minestom, the Kotlin stdlib and coroutines are shared rather
  than duplicated per plugin. See [ADR-0004](0004-classloader-architecture.md).
- No embeddable use case is supported in v1. Extracting a library module later is
  mechanical; building the boundary now would give it exactly one consumer.
