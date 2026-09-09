# ADR-0013: What mistra-api does and does not provide in v1

- Status: Accepted
- Date: 2026-09-10

## Context

A plugin platform accretes convenience APIs. Each one added to `mistra-api` is a
compatibility commitment, and each one plugins can reach past to raw Minestom is
one that did not need to exist.

## Decision

`mistra-api` provides, and nothing else:

- Plugin loading, the descriptor, and classloader isolation
  ([ADR-0003](0003-plugin-descriptor.md), [ADR-0004](0004-classloader-architecture.md)).
- The lifecycle hooks ([ADR-0006](0006-plugin-lifecycle-hooks.md)).
- A per-plugin coroutine scope and dispatchers
  ([ADR-0009](0009-per-plugin-coroutine-scope.md)).
- A per-plugin event registry ([ADR-0010](0010-per-plugin-event-node.md)).
- A per-plugin **data directory**: `plugins/<name>/`, created before `onInit` and
  exposed as `plugin.dataDirectory: Path`.
- The library loader API ([ADR-0005](0005-library-loading.md)).

Explicitly **not** in v1:

| Not provided | Rationale |
|---|---|
| Configuration handling | Out of scope. mistra maps the data directory; what a plugin writes there is its own business. No `saveDefaultConfig`, no bundled-resource extraction, no typed config accessor. |
| Service registry | Plugin-to-plugin APIs already work by declaring a dependency and calling the other plugin's classes — that is what the combinable classloader groups are for. A registry would be a second way to do the same thing. |
| Command registration wrapper | Minestom's `CommandManager` is directly reachable. A wrapper would exist only to auto-unregister on disable, and plugins are not unloaded at runtime ([ADR-0011](0011-no-runtime-unload.md)). |
| Permissions | Not mistra's concern. |

## Consequences

- Plugins reach for raw Minestom APIs for anything not listed above, and mistra
  does not shadow or wrap them.
- Commands registered by a plugin outlive a failed plugin's disable, because
  nothing unregisters them. Acceptable given the server is booting or shutting
  down in every case where that matters.
- Adding any of the deferred items later is additive and non-breaking, which is
  why deferring them costs little.
