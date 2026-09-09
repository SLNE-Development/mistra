# ADR-0010: One event node per plugin

- Status: Accepted
- Date: 2026-09-10

## Context

Every server needs listener registration, so it belongs in mistra rather than in
each plugin. `surf-minestom-lobby` registers every core service's and every
plugin's listeners onto **one shared** `EventNode`, attached to
`GlobalEventHandler` as a unit. Detaching it removes everybody's listeners at
once; there is no per-plugin unregistration. surf also carries a second,
disconnected listener model (`SuspendingEventNode`) with its own priority and
registration semantics, which never joins the real event tree — two competing
models with no clear boundary between them.

Minestom's `EventNode.removeChild` detaches a node's entire subtree in one call.
Minestom's own (since removed) extension system used exactly that for unload.

## Decision

Each plugin gets its own `EventNode.all("mistra:<plugin-name>")`, attached as a
child of `GlobalEventHandler` before `onInit` and detached after `onStop` returns,
as part of that plugin's teardown ([ADR-0008](0008-failure-semantics.md)).

```kotlin
plugin.events.listen<PlayerSpawnEvent> { event -> ... }
plugin.events.listen(EventListener.builder(X::class.java) /* … */.build())
plugin.events.register(SomeEventRegistrar)
```

`EventRegistrar` keeps surf's `fun interface` convention, since it is a good way
to keep registration code out of the lifecycle hooks.

**Blocking listeners only.** `listen` takes a plain Minestom listener. A plugin
wanting async work calls `launch { }` inside it, which puts the fire-and-forget
semantics at the call site where they are visible:

```kotlin
plugin.events.listen<PlayerSpawnEvent> { e ->
    e.player.sendMessage("hi")          // on tick
    launch {                            // explicit
        val profile = repo.load(e.player)
        withContext(MistraDispatchers.Tick) { apply(profile) }
    }
}
```

No `listenSuspending`. A suspend listener launched into the plugin scope silently
breaks event cancellation — the event has already been dispatched by the time the
coroutine runs, so setting `isCancelled` does nothing. That trap is why surf's
`SuspendingEventNode` ended up disconnected from the real event tree.

## Consequences

- Per-plugin unregistration is a single `removeChild` call: no listener
  bookkeeping, no leaks, nothing to get wrong.
- One listener model, not two.
- Cross-plugin listener ordering is expressed through Minestom's own node
  priorities, which mistra exposes rather than reimplements.
