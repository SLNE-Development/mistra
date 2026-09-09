# ADR-0009: The coroutine scope belongs to the plugin, not the server

- Status: Accepted
- Date: 2026-09-10

## Context

`surf-minestom-lobby` hangs three `CoroutineScope`s off a global object
(`MinestomScopeProvider`): a tick scope, an async scope and a blocking scope. Each
gets its own fresh `SupervisorJob`, so they do not share a cancellable parent, and
nothing ever cancels them — they live for the process lifetime. Every plugin's
coroutines run in the same shared scope, so one plugin's in-flight work cannot be
cancelled when that plugin stops. Its `ServerProcess.launch` extension compounds
this by reading as instance-scoped while ignoring its receiver entirely.

## Decision

`MistraPlugin` **is** a `CoroutineScope`.

```kotlin
abstract class MistraPlugin : CoroutineScope {
    val dataDirectory: Path        // plugins/<name>/, created before onInit
    val logger: ComponentLogger
    val meta: PluginMeta
    val events: PluginEventRegistry

    final override val coroutineContext: CoroutineContext =
        SupervisorJob(mistraRootJob) +
        MistraDispatchers.Tick +
        CoroutineName(meta.name) +
        CoroutineExceptionHandler { _, t -> logger.error("Unhandled coroutine exception", t) }
}
```

`plugin.launch { }` therefore works with no ceremony, and the plugin's job is a
**child of a server-wide root job**, so shutdown cancels everything even if a
plugin never stops cleanly.

**Default dispatcher is the tick** (`ExecutionType.TICK_START`, via
`SchedulerManager.scheduleNextTick`). Touching world state from `launch { }` is
the common case and it should be the safe one; pushing blocking work off-tick is
the case that should require a visible `withContext`.

Dispatchers provided:

| Dispatcher | Backing |
|---|---|
| `MistraDispatchers.Tick` | `scheduleNextTick(block, TICK_START)` — the default |
| `MistraDispatchers.TickEnd` | `scheduleNextTick(block, TICK_END)` |
| `MistraDispatchers.IO` | virtual-thread-per-task executor |

`kotlinx.coroutines.Dispatchers.Default` remains available directly; mistra does
not wrap it.

`delay` and `withTimeout` work on the tick dispatchers through a `Delay`
implementation over
`scheduleTask(block, TaskSchedule.millis(n), TaskSchedule.stop())`, cancelling the
underlying Minestom `Task` when the coroutine cancels. This mechanism is lifted
from surf, where it is correct.

The tick dispatchers always dispatch; they do not short-circuit when already on a
tick thread. Minestom exposes no supported way to ask "am I on a tick thread"
(`TickThread` is public but `@ApiStatus.Internal`), and unconditional dispatch is
predictable.

**Cancellation happens after that plugin's `onStop` returns**: scope cancelled,
then joined with a timeout, then the event node detached, then the classloader
closed. `onStop` can therefore suspend freely and await its own in-flight work —
which is why it runs before `MinecraftServer.stopCleanly()`, while the scheduler
backing the tick dispatchers is still alive
([ADR-0006](0006-plugin-lifecycle-hooks.md)).

## Consequences

- Per-plugin cancellation is exact — the thing surf's global scopes could not do.
- A plugin doing blocking IO directly in `launch { }` stalls the tick. This is the
  deliberate trade for making world mutation safe by default; `MistraDispatchers.IO`
  is the documented remedy.
- `mistraRootJob` is a `SupervisorJob`, so one plugin's failure never cancels
  another's scope.
