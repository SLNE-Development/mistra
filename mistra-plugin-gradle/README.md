# mistra-plugin-yml

Generates `mistra-plugin.yml` from your Gradle build, so the plugin descriptor
that mistra loads is derived from facts the build already knows instead of being
hand-maintained alongside them.

The file is written to `build/generated/mistra-plugin-yml/` and wired into the
`main` source set's resources, so `jar` packages it at the jar root without any
further configuration. Every rule in [ADR-0003](../docs/adr/0003-plugin-descriptor.md)
is checked at build time — a descriptor mistake fails your build rather than the
server's start-up.

## Requirements

**Your Gradle daemon must run on Java 25.** Not just your compile toolchain — the
daemon itself. The plugin is compiled for Java 25, so an older daemon fails to
load it with `UnsupportedClassVersionError` before any of your build script runs.

If your daemon is older, point Gradle at a Java 25 JDK, for example in
`gradle.properties`:

```properties
org.gradle.java.home=/path/to/jdk-25
```

## Installation

The plugin is published to SLNE's reposilite. Add that repository — **and
`mavenCentral()`** — to `pluginManagement` in `settings.gradle.kts`. Both are
needed: reposilite serves the plugin, Maven Central serves its dependencies
(Configurate YAML and the Kotlin standard library).

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://reposilite.slne.dev/releases/") {
            name = "slne-repository-releases"
        }
    }
}
```

Then apply it alongside a JVM plugin:

```kotlin
// build.gradle.kts
plugins {
    kotlin("jvm") version "2.4.10"
    id("dev.slne.mistra.plugin-yml") version "0.1.0"
}
```

Applying it without `java` (or a plugin that brings `java`, such as
`kotlin("jvm")`) still registers the `generateMistraPluginDescription` task, but
nothing wires the result into your jar.

## Migrating from a hand-written descriptor

Delete `src/main/resources/mistra-plugin.yml` and move its contents into the
`mistra { }` block. If you leave it in place the build fails with a message
naming the file — two copies of `mistra-plugin.yml` cannot both be packaged.

## Configuration

Only `main` is required. `name`, `version` and `description` default from the
Gradle project (`project.name`, `project.version`, `project.description`), so
setting `version` in your build script is usually enough — but it must be set:
a project left at Gradle's default `unspecified` version is rejected rather than
shipped.

```kotlin
import dev.slne.mistra.gradle.LoadOrder

plugins {
    kotlin("jvm") version "2.4.10"
    id("dev.slne.mistra.plugin-yml") version "0.1.0"
}

version = "1.0.0"
description = "Does acme things"

mistra {
    // Required.
    main = "com.acme.AcmePlugin"

    // Optional; these three default from the Gradle project.
    name = "Acme"
    version = "1.0.0"
    description = "Does acme things"

    // Optional lifecycle entry points.
    bootstrapper = "com.acme.AcmeBootstrap"
    loader = "com.acme.AcmeLoader"

    // Optional metadata.
    authors = listOf("Wile E. Coyote")
    contributors = listOf("Road Runner")
    website = "https://acme.example"
    prefix = "ACME"

    // Alias names this plugin also satisfies for other plugins' dependencies.
    provides = listOf("LegacyAcme")

    // Isolation escape hatch; leave false unless you know you need it.
    hasOpenClassloader = false

    bootstrapDependencies {
        register("Foo") {
            load = LoadOrder.BEFORE   // BEFORE, AFTER or OMIT (default)
            required = true           // default true
            joinClasspath = true      // default true
        }
    }

    pluginDependencies {
        register("Bar") {
            load = LoadOrder.AFTER
            required = false
            joinClasspath = false
        }
    }
}
```

`name` must match `^[A-Za-z0-9_.-]+$` and may not be `mistra` or `minestom`
(case-insensitively); the same applies to every entry in `provides`. `main`,
`bootstrapper` and `loader` may not live under `dev.slne.mistra.` or
`net.minestom.`. A plugin may not depend on, or `provide`, itself.

`load` and `joinClasspath` are independent: `load` feeds the load-order graph,
`joinClasspath` feeds the visibility graph. The two `dependencies` sections match
the two lifecycle phases — `bootstrap` and `plugin`.

## Reference

- [ADR-0003](../docs/adr/0003-plugin-descriptor.md) — the descriptor schema, and
  what every field means.
- [ADR-0016](../docs/adr/0016-build-time-descriptor-generation.md) — why this
  plugin exists and why it demands a Java 25 daemon.
