# ADR-0014: Toolchain and dependency versions

- Status: Accepted
- Date: 2026-09-10

## Context

Minestom sets a hard floor: its Gradle toolchain is Java 25, it is built as a JPMS
module (`module net.minestom.server`), and its Javadoc targets release 25.
Consumers need a Java 25+ runtime. `surf-minestom-lobby` already builds at
`jvmToolchain(25)`, which is what makes its virtual-thread blocking dispatcher
possible.

## Decision

| Item | Value | Note |
|---|---|---|
| JVM toolchain | 25 | Minestom's floor, not a preference |
| Kotlin | 2.4.10 | matches surf |
| Minestom | `net.minestom:minestom:2026.08.28-26.2` | date-versioned `YYYY.MM.DD-<mcVersion>`, Maven Central |
| kotlinx-coroutines | 1.10.2 | |
| Configurate | for descriptor + `server.yml` parsing | as Paper and surf both use |
| maven-resolver (Eclipse Aether) | library resolution | [ADR-0005](0005-library-loading.md) |
| Guava | `common.graph` for the dependency graphs | [ADR-0007](0007-dependency-resolution.md) |
| Log4j2 + slf4j bridge + terminalconsoleappender | logging and console | as surf |
| Shadow | 9.6.1 | produces `mistra.jar` |
| JUnit | 6.x | |

Minestom snapshots publish to the Central Portal snapshot repository under the
same `net.minestom:minestom` coordinate with a `-SNAPSHOT` version; there is no
separate `minestom-snapshots` artifact.

Because plugins resolve Kotlin, coroutines and Minestom from the app classloader
([ADR-0004](0004-classloader-architecture.md)), these versions are effectively
part of mistra's public contract. A plugin cannot bring its own Kotlin.

**Not adopted from surf:** Guice (mistra has no DI container — the plugin
instance is the unit of composition), the vendored LuckPerms and spark composite
builds, Mixin and the Java agent, Komapper and the database stack, and
`gremlin-gradle` (mistra bundles its dependencies rather than downloading them at
runtime).

## Consequences

- mistra requires Java 25 at runtime. This is inherited, not chosen.
- A Minestom upgrade is a mistra release, since Minestom is bundled.
- Kotlin version bumps are breaking for plugins in principle, and need release
  notes.
