# ADR-0016: Build-time descriptor generation

- Status: Accepted
- Date: 2026-09-10

## Context

Hand-writing `mistra-plugin.yml` duplicates facts the Gradle build already knows
(name, version, description) and defers every schema mistake to server start.
`eldoriarpg/plugin-yml` solves this for Bukkit/Paper/Bungee/Nukkit by generating
the descriptor from a Gradle DSL.

## Decision

A fourth module, `mistra-plugin-gradle`, publishing the Gradle plugin
`dev.slne.mistra.plugin-yml`. It exposes a `mistra { }` extension and a
`generateMistraPluginDescription` task whose output is wired into the `main`
source set's resources.

**Not ported from plugin-yml:** `libraries.json` generation, the `library`
configuration, and the maven-central-proxy machinery — the bulk of plugin-yml's
complexity. ADR-0005 rejected a declarative `libraries:` list; mistra plugins
declare libraries programmatically through a `loader:` class.

**YAML is written with Configurate**, the same library `DescriptorLoader` parses
with, rather than plugin-yml's Jackson. What is written is parseable by
construction, and Gradle's own bundled Jackson cannot conflict with it.

**ADR-0003's validation rules are duplicated**, not shared. The alternatives were
to move `NamespaceChecker` into `mistra-api` — polluting the plugin author's
compile surface with machinery they never call, and putting it under ABI
validation — or to add a fifth shared module for roughly forty lines of regex.
Instead the rules are copied, and `DescriptorParityTest` generates a descriptor
through the real Gradle plugin and parses it with the real `DescriptorLoader`,
asserting both that valid input round-trips and that each rejection rule fires on
both sides. Drift is caught by a test rather than prevented by coupling, which
keeps `mistra-plugin-gradle` free of any dependency on the API or the server.

**JVM toolchain 25**, consistent with ADR-0014.

## Consequences

- **Applying this plugin requires the consumer's Gradle *daemon* to run on Java
  25**, which is a stricter demand than their compile toolchain being 25. This is
  the price of not deviating from ADR-0014; targeting Java 17 bytecode was the
  considered alternative.
- Descriptor rules now live in two places. `DescriptorParityTest` is load-bearing:
  if it is deleted or weakened, the two copies silently diverge.
- Generated dependency entries always write `required` and `join-classpath`
  explicitly. A dependency left entirely at its defaults would otherwise produce
  an empty YAML mapping, which Configurate does not reliably round-trip.
