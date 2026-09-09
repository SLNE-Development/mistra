# ADR-0006: Four lifecycle hooks

- Status: Accepted
- Date: 2026-09-10

## Context

Minestom exposes exactly two boot milestones: `MinecraftServer.init(auth)` and
`server.start(host, port)`. Managers (`SchedulerManager`, `GlobalEventHandler`,
`InstanceManager`, …) are constructed eagerly *inside* `init()`, so nothing is
available before it; Minestom's own Javadoc names the window between `init()` and
`start()` as where registration belongs.

Paper's lifecycle is bootstrap / load / enable / disable.
`surf-minestom-lobby`'s is suspend `start` / `afterStart` / `stop`.

A ten-hook design with `before`/`on`/`after` triplets around each milestone was
considered and rejected as more surface than the two real milestones justify.

## Decision

Four hooks, all optional overrides, all `suspend`.

```
bootstrap     all plugins    no managers exist yet
=== MinecraftServer.init(auth) ===
=== MistraPlugin instances constructed ===
onInit        all plugins    registration window
=== server.start(host, port) ===
onStart       all plugins    socket open, server accepting players
...running...
onStop        all plugins    reverse dependency order, server STILL ALIVE
=== MinecraftServer.stopCleanly() ===
```

`bootstrap` lives on a **separate** `MistraBootstrap` class, declared as
`bootstrapper:` in the descriptor, because at that point no `MinecraftServer`
manager exists and a plugin instance holding server state would be observing a
half-built server. The bootstrapper may optionally override `createPlugin` to
construct the plugin itself:

```kotlin
class MyBootstrap : MistraBootstrap {
    override suspend fun bootstrap(ctx: BootstrapContext) { }

    override fun createPlugin(ctx: BootstrapContext): MistraPlugin =
        MyPlugin(someDependency)
}
```

The default `createPlugin` reflectively instantiates `main:` via its no-arg
constructor.

**`onStop` runs before `stopCleanly()`, not after.** This is forced by Minestom:
`stopCleanly()` runs `scheduler.shutdown()` as its *first* step, so after it the
tick dispatcher is dead and any `withContext(MistraDispatchers.Tick)` inside a stop
hook would never resume. Running `onStop` while the server is still alive is the
only position where a stop hook can actually do work — flush state, send
messages, await in-flight coroutines.

**Phase-major, with a barrier per hook.** Every plugin's `onInit` completes before
any plugin's `onStart` begins. Within a hook, plugins run **sequentially** in
dependency order — reverse order for `onStop`. Determinism is worth more than
per-plugin parallelism, and a plugin wanting concurrency has its own scope to
`launch` into ([ADR-0009](0009-per-plugin-coroutine-scope.md)).

`BootstrapContext` exposes the resolved server config read-only, the plugin's data
directory, and a logger. System properties are settable there — that is the point
of running before `init()`. Auth stays config-owned; plugins do not change how
players authenticate.

## Consequences

- Hooks are split across two types (one on the bootstrapper, three on the plugin).
  Accepted, because it makes "plugin instance observes a half-built server"
  structurally impossible rather than merely documented.
- There is no hook meaning "every other plugin has finished registering" *within*
  the init phase. `onStart` is that point: by the time it runs, every plugin's
  `onInit` has completed. Cross-plugin handoff belongs there.
- The naming diverges from Paper's `onLoad`/`onEnable` vocabulary. `init` and
  `start` name the actual Minestom calls, which is worth more here than
  familiarity.
