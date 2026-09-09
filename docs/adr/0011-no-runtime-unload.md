# ADR-0011: No runtime plugin unload or reload

- Status: Accepted
- Date: 2026-09-10

## Context

Isolated classloaders make runtime unloading look achievable, and it is the
feature people expect from them. Paper deliberately does not support it. The
design choices it would force reach into every other part of the loader.

## Decision

Plugins load once at boot and are closed at shutdown. No unload API, no reload
command.

Consequences that follow directly, and that other ADRs rely on:

- Classloader groups are **frozen snapshots**, not live views
  ([ADR-0004](0004-classloader-architecture.md)).
- Each plugin's `JarFile` is opened once and held for the loader's lifetime.
- The resolved dependency graph is retained but never recomputed after boot,
  except for the per-phase visibility rebuild
  ([ADR-0007](0007-dependency-resolution.md)).

Changing a plugin means restarting the server.

## Consequences

- The loader stays substantially simpler: no reference-counted teardown, no
  refusal-to-unload-while-depended-upon logic, no group invalidation cascade.
- Classloader leaks are avoided rather than mitigated. The unsolvable part of
  unloading — a peer plugin having cached a `Class` or instance reference, pinning
  the whole loader — never arises.
- The per-plugin event node ([ADR-0010](0010-per-plugin-event-node.md)) and
  coroutine scope ([ADR-0009](0009-per-plugin-coroutine-scope.md)) already provide
  complete teardown, so a future unload feature would not start from zero. Nothing
  is built speculatively to enable it.
