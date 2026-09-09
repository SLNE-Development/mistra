# ADR-0004: Isolated-but-combinable classloaders

- Status: Accepted
- Date: 2026-09-10

## Context

`surf-minestom-lobby` has no classloader isolation at all: its plugins are
`ServiceLoader`-discovered Guice modules on one flat classpath, composed at build
time. Two plugins with conflicting transitive dependency versions are a link-time
problem nothing mediates. Minestom's own extension system, which did have
per-extension `URLClassLoader`s, was removed in 2024 (PR #1937) and is not coming
back. Paper's `io.papermc.paper.plugin` subsystem is the reference design.

## Decision

Reimplement Paper's model. Each plugin gets **two** loaders.

```
        app classloader (mistra.jar)              Minestom, Kotlin stdlib,
        = JVM parent of everything below          coroutines, mistra-api
             |  parent                    |  parent
   MistraPluginClassLoader  ----------->  library URLClassLoader
     URLs = [own jar]         sibling       URLs = resolved artifacts
             |
             |  group (a peer list, NOT a parent)
   PluginClassLoaderGroup
     frozen snapshot of peers this plugin may see, rebuilt per phase
```

**Lookup order** for `loadClass(name, resolve, checkGroup = true, checkLibraries = true)`:

1. Parent (app loader): Minestom, Kotlin stdlib, coroutines, mistra-api.
2. Own jar, via `findClass`.
3. Own libraries, via the sibling loader.
4. Group: peer plugins, via `group.getClassByName(name, resolve, requester)`.

**Cycle safety.** When the group delegates into a peer it calls
`peer.loadClass(name, resolve, checkGroup = false, checkLibraries = true)`. Group
recursion is capped at depth 1, so a circular dependency graph cannot produce
infinite delegation. That single `false` is the entire mechanism.

**Group construction.** A `MistraClassLoaderStorage` instance — owned by the
server, not a global static, so it is testable — holds a global group and every
registered group. Each plugin registers a `StaticPluginClassLoaderGroup`: a list
frozen at registration time, filtered by

```kotlin
{ candidate -> dependencyContext.isTransitiveDependency(me, candidate) }
```

This is graph **reachability**, not direct-neighbour lookup, so a transitive
dependency is visible and `provides` aliases fold into the check. Groups are
rebuilt once per phase because `dependencies.bootstrap` and `dependencies.plugin`
can differ; the physical classloader is reused with a new access predicate.

`has-open-classloader: true` registers into the global group instead, seeing
everything. `join-classpath: false` removes a dependency from the visibility
graph while leaving its load-order edge intact.

**Resources are not shared.** `getResource`/`getResources` search own jar plus own
libraries only, never the group — otherwise identically-named resources across
plugins collide.

**Class definition:** `JarFile` opened once with verification and held for the
loader's lifetime; `definePackage` from the jar manifest so sealing works;
`CodeSource` from the jar URL plus `entry.codeSigners` so signed jars stay
verifiable; `registerAsParallelCapable()`; a namespace check rejecting plugin
classes under `dev.slne.mistra.*` and `net.minestom.*`.

## Consequences

- A plugin sees another plugin's classes only via a declared (possibly
  transitive) dependency, or via the open-classloader escape hatch. Enforcement is
  structural: an unrelated loader is simply absent from the peer list.
- Kotlin and coroutines resolve from the parent, so plugins do not each ship a
  runtime copy — but a plugin cannot use a different Kotlin version either.
- Held-open `JarFile`s and frozen group snapshots both assume plugins are never
  unloaded. See [ADR-0011](0011-no-runtime-unload.md).
- Not carried over from Paper: the Spigot legacy group and its always-open model,
  `plugin.yml`, `LegacyPluginLoadingStrategy`, `update-folder`, and the bytecode
  modifier hook (Paper's is a no-op stub reserved for NMS remapping).
