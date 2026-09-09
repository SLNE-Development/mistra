# ADR-0002: Two modules — mistra-api and mistra-server

- Status: Accepted
- Date: 2026-09-10

## Context

A third `mistra-core` module holding the loader as a reusable library was
considered, separating loading mechanics from the launcher.

## Decision

Two modules.

| Module | Contents | Published |
|---|---|---|
| `mistra-api` | `MistraPlugin`, `MistraBootstrap`, `MistraPluginLoader`, `MistraClasspathBuilder`, `MavenLibraryResolver`, `JarLibrary`, `BootstrapContext`, `PluginMeta`, event registry, coroutine API | yes, to a Maven repo |
| `mistra-server` | classloaders, groups, storage, discovery/provider pipeline, dependency graphs, descriptor parsing, library resolution, phase engine, `main()`, logging, console, shutdown | shadowed to `mistra.jar` |

`mistra-api` declares its dependencies as `compileOnlyApi` (Minestom, coroutines,
Adventure), mirroring `surf-minestom-lobby-api`: the API module exposes those
types without bundling them, and `mistra-server` supplies them at runtime.

## Consequences

- Given [ADR-0001](0001-shipping-shape-fat-jar-launcher.md), a separate core
  module would have one consumer. Not built.
- Loader internals are tested from `mistra-server`'s own test source set rather
  than across a module boundary.
- Plugins cannot accidentally compile against loader internals, because those
  live in a module plugins never depend on.
