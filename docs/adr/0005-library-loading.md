# ADR-0005: Libraries are declared by a loader class, not in the descriptor

- Status: Accepted
- Date: 2026-09-10

## Context

Plugins need third-party Maven dependencies without shading them, and without two
plugins' copies colliding. Bukkit's `plugin.yml` had a declarative `libraries:`
list; Paper replaced it with a programmatic `loader:` class. `surf-minestom-lobby`
has no equivalent — its `gremlin-gradle` `runtimeDownload` resolves the *server's*
own dependencies onto one flat classpath at runtime, which is a different problem.

## Decision

Programmatic only, exact Paper parity. A plugin may declare `loader:` in its
descriptor:

```kotlin
class MyLoader : MistraPluginLoader {
    override fun classloader(builder: MistraClasspathBuilder) {
        val resolver = MavenLibraryResolver()
        resolver.addRepository(
            RemoteRepository.Builder("central", "default", MAVEN_CENTRAL).build()
        )
        resolver.addDependency(
            Dependency(DefaultArtifact("com.zaxxer:HikariCP:7.0.2"), null)
        )
        builder.addLibrary(resolver)
    }
}
```

`MistraClasspathBuilder.addLibrary(ClassPathLibrary)` collects declarations;
resolution is deferred until the classpath is actually built. Two built-in
implementations: `MavenLibraryResolver` (Eclipse Aether / maven-resolver,
transitive) and `JarLibrary` (a single on-disk jar).

The loader class is instantiated on a **throwaway classloader**, not the plugin's
real one. This is load-bearing: static state a `MistraPluginLoader` sets cannot
leak into the plugin's runtime.

Resolved artifacts go into one flat `URLClassLoader` per plugin, a **sibling** of
the plugin's own loader — see [ADR-0004](0004-classloader-architecture.md).

No declarative `libraries:` list in the descriptor.

## Consequences

- Every plugin needing a library writes a small class, even for a single artifact.
  Accepted for parity, and because the programmatic form handles private repos,
  credentials and conditional dependencies that a static list cannot.
- Two plugins depending on different versions of the same artifact each get their
  own copy in their own library loader, and neither sees the other's.
- A declared dependency's own libraries are reachable through group delegation,
  because peer lookup passes `checkLibraries = true`. Unrelated plugins' libraries
  are not.
