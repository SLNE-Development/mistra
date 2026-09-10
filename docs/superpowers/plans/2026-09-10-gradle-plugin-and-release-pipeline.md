# Gradle Descriptor Plugin and Release Pipeline Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
>
> **subagent-driven-development is explicitly permitted for this plan.** The user's global instructions normally forbid it and mandate executing-plans; in the session that produced this plan the user overrode that constraint by name, for this plan. Prefer SDD here.
>
> Do **not** create a git worktree — that global instruction was *not* overridden and still stands. Work directly in the current checkout (`version/26.2`).

**Goal:** Give mistra a build-time `mistra-plugin.yml` generator (the plugin-yml equivalent), ABI-guard the plugin-facing API, and publish artifacts to reposilite plus the server fat jar to GitHub releases.

**Architecture:** A fourth Gradle module, `mistra-plugin-gradle`, exposes a `mistra { }` DSL and a `generateMistraPluginDescription` task that maps the extension into a plain serializable model, validates it against ADR-0003's rules, and writes YAML through the same Configurate library the server parses with. The generated file is wired into `main` resources so it lands in the plugin jar. Release engineering is repo-local: `gradle.properties` carries `group`/`version`/`snapshot`, the root build installs the reposilite repository on every module that applies `maven-publish`, and two GitHub Actions workflows on self-hosted runners cover test and publish-plus-release.

**Tech Stack:** Kotlin 2.4.10 (JVM toolchain 25), Gradle 9.7.1, `java-gradle-plugin` + Gradle TestKit, Configurate YAML 4.2.0, JUnit 6.1.3, Kotlin built-in ABI validation, GitHub Actions.

**Spec:** No separate spec document — the user asked for the plan directly. `docs/adr/` is the standing spec; this plan adds ADR-0015 and ADR-0016 as part of its own tasks. Read `docs/adr/README.md`, then ADR-0003 (descriptor schema), ADR-0005 (why there is no `libraries:` list) and ADR-0014 (toolchain) before starting.

## Global Constraints

- **JVM toolchain 25 for every module, including `mistra-plugin-gradle`.** [ADR-0014] This was a deliberate choice over targeting Java 17: it keeps one toolchain across the repo, at the cost that **anyone applying the Gradle plugin must run their Gradle daemon on Java 25**, not merely their compile toolchain. Record this in ADR-0016; do not silently lower the target.
- **Kotlin 2.4.10**, **Configurate 4.2.0**, **JUnit 6.1.3**, **Gradle 9.7.1**. [ADR-0014]
- **Descriptor keys are kebab-case.** `has-open-classloader`, `join-classpath`. Dependency sections are `bootstrap` and `plugin` — *not* Paper's `server`. [ADR-0003]
- **`load` is emitted lowercase** (`before` / `after`) to match ADR-0003's documented spelling. Absent `load` means `OMIT`.
- **No declarative `libraries:` list, ever.** [ADR-0005] Libraries come from a programmatic `loader:` class. plugin-yml's `libraries.json` generation, its `library` configuration and its maven-central-proxy machinery are **out of scope** and must not be ported.
- **`mistra-plugin-gradle` must not depend on `mistra-api` or `mistra-server` in `main`.** Only in `test`. The validation rules are deliberately duplicated; a round-trip test (Task 7) catches drift.
- **Root package is `dev.slne.mistra`.** The Gradle plugin uses `dev.slne.mistra.gradle.*`.
- **Reposilite `/releases` rejects `-SNAPSHOT`.** `snapshot=false` in `gradle.properties`. Bump `version` before each release or the repository will reject a duplicate coordinate.
- **The fat jar stays `mistra.jar`**, unversioned. [ADR-0001]
- **Every task ends with a commit.** Conventional-commit prefixes (`feat:`, `fix:`, `test:`, `build:`, `ci:`, `docs:`).

---

## File Structure

### `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/`

| File | Responsibility |
|---|---|
| `MistraPluginYmlPlugin.kt` | The `Plugin<Project>`: creates the extension, registers the task, wires generated output into `main` resources |
| `MistraPluginDescription.kt` | The `mistra { }` extension and the `MistraDependency` container element |
| `DescriptorModel.kt` | Plain `Serializable` snapshot of the extension (`DescriptorModel`, `DependencyModel`, `LoadOrder`) — the task's `@Input` |
| `GenerateMistraPluginDescription.kt` | The task: validate, then write |
| `DescriptorWriter.kt` | Model → Configurate node tree → `mistra-plugin.yml` |
| `MistraDescriptorValidator.kt` | ADR-0003 rules, duplicated from the server's `NamespaceChecker` + `PluginDescriptor.validate()` |
| `InvalidPluginDescriptionException.kt` | Thrown by the validator |

### `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/`

| File | Responsibility |
|---|---|
| `TestProject.kt` | Shared GradleRunner fixture: writes a temp build, runs a task, returns the generated file |
| `DescriptorWriterTest.kt` | Unit tests over emitted YAML text |
| `MistraDescriptorValidatorTest.kt` | Unit tests over each ADR-0003 rule |
| `PluginFunctionalTest.kt` | GradleRunner: task registration, project defaults, jar packaging |
| `DescriptorParityTest.kt` | Generated file parsed by the **real** `DescriptorLoader` + `validate()` |

### Modified

| File | Change |
|---|---|
| `settings.gradle.kts` | `include("mistra-plugin-gradle")` |
| `gradle.properties` | `group`, `version`, `snapshot` |
| `build.gradle.kts` (root) | Compose version from properties; propagate `group`/`version` to subprojects; install reposilite repository |
| `mistra-api/build.gradle.kts` | `abiValidation()`, `withSourcesJar()` |
| `mistra-api/api/mistra-api.api` | **New**, committed ABI reference dump |
| `.github/workflows/test.yml` | **New** |
| `.github/workflows/publish.yml` | **New** |
| `docs/adr/0015-publishing-and-release.md` | **New** |
| `docs/adr/0016-build-time-descriptor-generation.md` | **New** |
| `docs/adr/README.md` | Two new index rows |

---

## Task 1: Coordinates, versioning and the reposilite repository

`mistra-api` currently resolves to `mistra:mistra-api:unspecified` — the root build sets `group`/`version` on the *root project only*, and Gradle subprojects do not inherit `version` at all. The existing `maven-publish` block would push garbage coordinates. Fix that first; everything else depends on it.

**Files:**
- Modify: `gradle.properties`
- Modify: `build.gradle.kts` (root)
- Modify: `mistra-api/build.gradle.kts`
- Create: `docs/adr/0015-publishing-and-release.md`
- Modify: `docs/adr/README.md`

**Interfaces:**
- Consumes: nothing.
- Produces: project properties `group=dev.slne.mistra`, `version=0.1.0`, `snapshot=false`; every module applying `maven-publish` gains a repository named `slne-repository-releases` at `https://reposilite.slne.dev/releases/` authenticated from `SLNE_RELEASES_REPO_USERNAME` / `SLNE_RELEASES_REPO_PASSWORD`. Task 3 relies on this being automatic. Task 9 relies on `./gradlew properties` printing `version:`.

- [ ] **Step 1: Capture the current broken state**

Run: `./gradlew :mistra-api:properties -q --console=plain | grep -E "^(group|version):"`

Expected, and this is the bug you are fixing:

```
group: mistra
version: unspecified
```

- [ ] **Step 2: Add the coordinate properties**

Append to `gradle.properties`:

```properties
group=dev.slne.mistra
version=0.1.0
# Reposilite /releases rejects -SNAPSHOT. Flip to true only alongside a
# snapshots repository URL. See ADR-0015.
snapshot=false
```

- [ ] **Step 3: Compose the version and propagate coordinates**

Replace the whole of the root `build.gradle.kts` with:

```kotlin
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
}

val snapshot = (findProperty("snapshot") as String).toBooleanStrict()

group = findProperty("group") as String
version = findProperty("version") as String + if (snapshot) "-SNAPSHOT" else ""

subprojects {
    // Gradle does NOT inherit `version` from the parent, and derives `group` from
    // the root project's *name* rather than its group. Without these two lines
    // mistra-api publishes as `mistra:mistra-api:unspecified`.
    group = rootProject.group
    version = rootProject.version

    repositories { mavenCentral() }

    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(25)
        }
    }

    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories {
                maven("https://reposilite.slne.dev/releases/") {
                    name = "slne-repository-releases"
                    credentials {
                        username = System.getenv("SLNE_RELEASES_REPO_USERNAME")
                        password = System.getenv("SLNE_RELEASES_REPO_PASSWORD")
                    }
                }
            }
        }
    }

    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}
```

- [ ] **Step 4: Verify the coordinates are now correct**

Run: `./gradlew :mistra-api:properties -q --console=plain | grep -E "^(group|version):"`

Expected:

```
group: dev.slne.mistra
version: 0.1.0
```

- [ ] **Step 5: Verify the repository is wired**

Run: `./gradlew :mistra-api:tasks --all -q --console=plain | grep -i "slne-repository-releases"`

Expected: a line containing `publishMavenPublicationToSlne-repository-releasesRepository`. The dash-laden task name is normal — the workflow calls plain `publish`, never this name.

- [ ] **Step 6: Add the sources jar**

In `mistra-api/build.gradle.kts`, directly after the `plugins { }` block, add:

```kotlin
java { withSourcesJar() }
```

No javadoc jar: `mistra-api` is pure Kotlin, so `withJavadocJar()` produces a near-empty artifact and Dokka is not worth the dependency.

- [ ] **Step 7: Verify the sources jar builds**

Run: `./gradlew :mistra-api:sourcesJar -q --console=plain && ls mistra-api/build/libs/`

Expected: `mistra-api-0.1.0-sources.jar` alongside `mistra-api-0.1.0.jar`.

- [ ] **Step 8: Write ADR-0015**

Create `docs/adr/0015-publishing-and-release.md`:

````markdown
# ADR-0015: Publishing and release pipeline

- Status: Accepted
- Date: 2026-09-10

## Context

mistra needs to publish `mistra-api` (what plugins compile against) and
`mistra-plugin-gradle` (the descriptor generator) to the SLNE reposilite, and to
ship `mistra.jar` where server operators can find it. `SLNE-Development/surf-api`
solves the same problem by calling a shared reusable workflow,
`SLNE-Development/surf-workflows/.github/workflows/build-publish-release-gradle.yml`.

## Decision

**Repo-local workflows**, on `self-hosted` runners, rather than calling the shared
reusable workflow.

The shared workflow does `shadowJar` -> `checkKotlinAbi` -> `publish` -> release,
and would have worked. It is not used because it **never runs the tests**: nothing
between checkout and `publish` executes a test task. Owning the workflow locally
lets `./gradlew build` — which transitively includes `test` and `checkKotlinAbi` —
gate publication.

Conventions kept identical to surf, so the two repos stay legible to the same
people:

| Item | Value |
|---|---|
| Repository | `https://reposilite.slne.dev/releases/`, name `slne-repository-releases` |
| Credentials | env `SLNE_RELEASES_REPO_USERNAME` / `SLNE_RELEASES_REPO_PASSWORD` |
| Version source | `gradle.properties` `version` + `snapshot` |
| Release trigger | push to `version/*` |
| Runner | `self-hosted`, GraalVM 25 |

Published: `mistra-api` (with sources jar) and `mistra-plugin-gradle` (main
artifact plus its `dev.slne.mistra.plugin-yml.gradle.plugin` marker).
`mistra-server` is **not** published as a library — nothing compiles against it,
since plugins target `mistra-api` only. Its fat jar is attached to the GitHub
release instead, keeping the name `mistra.jar` per ADR-0001.

`snapshot=false`. Reposilite `/releases` rejects `-SNAPSHOT` coordinates, and no
snapshots repository has been set up.

## Consequences

- Every push to `version/*` is a real release. `version` must be bumped first or
  reposilite rejects the duplicate coordinate.
- The workflow duplicates logic that the org's shared workflow already has, and
  will drift from it. Accepted in exchange for testing before publishing.
- `group`/`version` are propagated to subprojects explicitly in the root build.
  Gradle does not inherit `version`, and derives `group` from the root project's
  name — before this ADR, `mistra-api` resolved to `mistra:mistra-api:unspecified`.
````

- [ ] **Step 9: Index ADR-0015**

In `docs/adr/README.md`, add to the table after the ADR-0014 row:

```markdown
| [0015](0015-publishing-and-release.md) | Publishing and release pipeline |
```

- [ ] **Step 10: Verify the whole build still passes**

Run: `./gradlew build --console=plain`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 11: Commit**

```bash
git add gradle.properties build.gradle.kts mistra-api/build.gradle.kts docs/adr/
git commit -m "build: fix publication coordinates and wire the reposilite repository"
```

---

## Task 2: ABI validation on `mistra-api`

**Files:**
- Modify: `mistra-api/build.gradle.kts`
- Create: `mistra-api/api/mistra-api.api`

**Interfaces:**
- Consumes: Task 1's coordinates.
- Produces: `checkKotlinAbi` / `updateKotlinAbi` on `:mistra-api`, and `checkKotlinAbi` is a dependency of `check` — so `./gradlew build` covers ABI with no extra workflow step. Tasks 8 and 9 rely on that.

- [ ] **Step 1: Enable ABI validation**

Append to `mistra-api/build.gradle.kts`:

```kotlin
// ADR-0016. The reference dump lives at api/mistra-api.api and is committed.
// checkKotlinAbi is registered as a dependency of `check`, so `./gradlew build`
// validates the ABI. `abiValidation()` with no argument is what enables it —
// the older `abiValidation { enabled.set(true) }` form is deprecated and removed.
@OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
kotlin { abiValidation() }
```

- [ ] **Step 2: Run the check and watch it fail**

Run: `./gradlew :mistra-api:checkKotlinAbi --console=plain`
Expected: FAIL — there is no reference dump yet to compare against.

- [ ] **Step 3: Generate the reference dump**

Run: `./gradlew :mistra-api:updateKotlinAbi --console=plain`
Then: `head -5 mistra-api/api/mistra-api.api`

Expected: the file exists and starts with

```
public final class dev/slne/mistra/api/coroutine/MistraDispatchers {
```

- [ ] **Step 4: Run the check and watch it pass**

Run: `./gradlew :mistra-api:checkKotlinAbi --console=plain`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 5: Prove the guard actually guards**

This is the real test of the task — an ABI check that cannot fail is worthless.

Temporarily append to `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/PluginMeta.kt`:

```kotlin
/** TEMPORARY - delete after verifying checkKotlinAbi fails. */
fun abiCanaryDoNotKeep(): Int = 42
```

Run: `./gradlew :mistra-api:checkKotlinAbi --console=plain`
Expected: FAIL, with a diff mentioning `abiCanaryDoNotKeep`.

Now delete those two lines and re-run:

Run: `./gradlew :mistra-api:checkKotlinAbi --console=plain`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 6: Confirm `build` covers it**

Run: `./gradlew :mistra-api:check -m --console=plain | grep checkKotlinAbi`
Expected: a line `:mistra-api:checkKotlinAbi SKIPPED` — proving `check` depends on it in dry-run mode.

- [ ] **Step 7: Verify the canary is really gone**

Run: `git diff --stat mistra-api/src`
Expected: **no output**. If anything prints, you left the canary behind — remove it.

- [ ] **Step 8: Commit**

```bash
git add mistra-api/build.gradle.kts mistra-api/api/mistra-api.api
git commit -m "build(api): validate the public ABI against a committed reference dump"
```

---

## Task 3: The `mistra-plugin-gradle` module and plugin registration

**Files:**
- Modify: `settings.gradle.kts`
- Create: `mistra-plugin-gradle/build.gradle.kts`
- Create: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraPluginYmlPlugin.kt`
- Create: `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/TestProject.kt`
- Create: `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/PluginFunctionalTest.kt`
- Create: `docs/adr/0016-build-time-descriptor-generation.md`
- Modify: `docs/adr/README.md`

**Interfaces:**
- Consumes: Task 1's publishing wiring (applies automatically via `plugins.withId("maven-publish")`).
- Produces: plugin id `dev.slne.mistra.plugin-yml`, implementation class `dev.slne.mistra.gradle.MistraPluginYmlPlugin`, task name `generateMistraPluginDescription`. Test helpers `TestProject.create(root: Path)`, `TestProject.build(buildScript: String, vararg args: String): BuildResult`, `TestProject.buildAndFail(...)`, `TestProject.descriptorText(): String`, `TestProject.dir: Path` — used by Tasks 5, 6 and 7.

- [ ] **Step 1: Include the module**

In `settings.gradle.kts`, after `include("mistra-server")`:

```kotlin
include("mistra-plugin-gradle")
```

- [ ] **Step 2: Write the module build script**

Create `mistra-plugin-gradle/build.gradle.kts`:

```kotlin
plugins {
    `java-gradle-plugin`
    `maven-publish`
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    implementation(libs.configurate.yaml)

    testImplementation(libs.junit.jupiter)
    testImplementation(gradleTestKit())
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.launcher)
}

gradlePlugin {
    plugins.create("mistraPluginYml") {
        id = "dev.slne.mistra.plugin-yml"
        implementationClass = "dev.slne.mistra.gradle.MistraPluginYmlPlugin"
        displayName = "mistra plugin descriptor generator"
        description = "Generates mistra-plugin.yml from the Gradle build. See ADR-0003."
    }
}

// `java-gradle-plugin` together with `maven-publish` already creates the
// `pluginMaven` publication and the `dev.slne.mistra.plugin-yml.gradle.plugin`
// marker. Declaring another publication here would publish the module twice.
```

- [ ] **Step 3: Write the failing functional test**

Create `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/TestProject.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * A throwaway single-project Gradle build with the plugin under test applied.
 *
 * `withPluginClasspath()` injects the plugin's own runtime classpath, which is why
 * the temp build needs no repository declaration to find Configurate.
 */
class TestProject(val dir: Path) {

    fun build(buildScript: String, vararg args: String): BuildResult =
        runner(buildScript, *args).build()

    fun buildAndFail(buildScript: String, vararg args: String): BuildResult =
        runner(buildScript, *args).buildAndFail()

    private fun runner(buildScript: String, vararg args: String): GradleRunner {
        dir.resolve("settings.gradle.kts").writeText("""rootProject.name = "test-plugin"""")
        dir.resolve("build.gradle.kts").writeText(buildScript)
        return GradleRunner.create()
            .withProjectDir(dir.toFile())
            .withPluginClasspath()
            .withArguments(*args, "--stacktrace")
            .forwardOutput()
    }

    /** Reads the generated descriptor, failing loudly if the task did not produce one. */
    fun descriptorText(): String {
        val file = dir.resolve("build/generated/mistra-plugin-yml/mistra-plugin.yml")
        check(Files.exists(file)) { "no descriptor generated at $file" }
        return Files.readString(file)
    }

    companion object {
        fun create(root: Path): TestProject = TestProject(root.also { it.createDirectories() })
    }
}
```

Create `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/PluginFunctionalTest.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginFunctionalTest {

    @Test
    fun `registers the generate task`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        val result = project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertEquals(
            TaskOutcome.SUCCESS,
            result.task(":generateMistraPluginDescription")?.outcome,
        )
        assertTrue(project.descriptorText().contains("main: com.acme.AcmePlugin"))
    }
}
```

- [ ] **Step 4: Run the test to verify it fails**

Run: `./gradlew :mistra-plugin-gradle:test --console=plain`
Expected: FAIL. Do not over-interpret the mechanism: `src/main` is empty at this point, so the module and the test both compile, and the failure comes at test runtime when GradleRunner cannot apply the plugin id.

- [ ] **Step 5: Write a stub plugin so the shape is real but the behaviour is not**

Create `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraPluginYmlPlugin.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Generates `mistra-plugin.yml` from the Gradle build. ADR-0016.
 *
 * The descriptor schema is ADR-0003's. This plugin deliberately does NOT
 * implement plugin-yml's `libraries.json` generation: ADR-0005 rejected a
 * declarative library list outright.
 */
class MistraPluginYmlPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        TODO("Tasks 4-6 fill this in")
    }
}
```

Run: `./gradlew :mistra-plugin-gradle:test --console=plain`
Expected: FAIL, but now from the plugin *running* and hitting `TODO`, not from compilation. The module itself compiles — that is what this step proves. Leave the test red; Task 5 makes it green.

- [ ] **Step 6: Verify publication wiring came for free**

Run: `./gradlew :mistra-plugin-gradle:tasks --all -q --console=plain | grep -iE "publish.*(PluginMaven|Marker)" | head`

Expected: tasks for both `pluginMaven` and the `dev.slne.mistra.plugin-yml.gradle.plugin` marker publication, targeting `Slne-repository-releasesRepository`. If the marker is missing, `gradlePlugin.plugins.create` did not run — recheck Step 2.

- [ ] **Step 7: Write ADR-0016**

Create `docs/adr/0016-build-time-descriptor-generation.md`:

````markdown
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
````

- [ ] **Step 8: Index ADR-0016**

In `docs/adr/README.md`, add after the ADR-0015 row:

```markdown
| [0016](0016-build-time-descriptor-generation.md) | Build-time descriptor generation |
```

- [ ] **Step 9: Commit**

```bash
git add settings.gradle.kts mistra-plugin-gradle docs/adr/
git commit -m "build: add the mistra-plugin-gradle module skeleton"
```

---

## Task 4: The descriptor model and the YAML writer

**Files:**
- Create: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/DescriptorModel.kt`
- Create: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/DescriptorWriter.kt`
- Test: `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/DescriptorWriterTest.kt`

**Interfaces:**
- Consumes: Task 3's module.
- Produces:
  - `enum class LoadOrder { BEFORE, AFTER, OMIT }`
  - `data class DependencyModel(name: String, load: LoadOrder, required: Boolean, joinClasspath: Boolean) : Serializable`
  - `data class DescriptorModel(name, version, main, bootstrapper, loader, provides, hasOpenClassloader, description, authors, contributors, website, prefix, bootstrapDependencies, pluginDependencies) : Serializable` — all `String` except `provides`/`authors`/`contributors` (`List<String>`), `hasOpenClassloader` (`Boolean`), the two dependency lists (`List<DependencyModel>`), and the four nullable `String?` fields `bootstrapper`, `loader`, `description`, `website`, `prefix`
  - `object DescriptorWriter { fun write(model: DescriptorModel, target: Path) }`

  Tasks 5, 6 and 7 all consume these exact names.

- [ ] **Step 1: Write the failing writer test**

Create `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/DescriptorWriterTest.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DescriptorWriterTest {

    private fun model(
        name: String = "Acme",
        version: String = "1.0.0",
        provides: List<String> = emptyList(),
        hasOpenClassloader: Boolean = false,
        bootstrapDependencies: List<DependencyModel> = emptyList(),
        pluginDependencies: List<DependencyModel> = emptyList(),
    ) = DescriptorModel(
        name = name,
        version = version,
        main = "com.acme.AcmePlugin",
        bootstrapper = null,
        loader = null,
        provides = provides,
        hasOpenClassloader = hasOpenClassloader,
        description = null,
        authors = emptyList(),
        contributors = emptyList(),
        website = null,
        prefix = null,
        bootstrapDependencies = bootstrapDependencies,
        pluginDependencies = pluginDependencies,
    )

    private fun write(model: DescriptorModel, tmp: Path): String {
        val target = tmp.resolve("mistra-plugin.yml")
        DescriptorWriter.write(model, target)
        return Files.readString(target)
    }

    @Test
    fun `writes the three required keys`(@TempDir tmp: Path) {
        val yaml = write(model(), tmp)

        assertTrue(yaml.contains("name: Acme"), yaml)
        assertTrue(yaml.contains("version: 1.0.0"), yaml)
        assertTrue(yaml.contains("main: com.acme.AcmePlugin"), yaml)
    }

    @Test
    fun `omits absent optional keys entirely`(@TempDir tmp: Path) {
        val yaml = write(model(), tmp)

        assertFalse(yaml.contains("bootstrapper"), yaml)
        assertFalse(yaml.contains("loader"), yaml)
        assertFalse(yaml.contains("website"), yaml)
        assertFalse(yaml.contains("provides"), yaml)
        assertFalse(yaml.contains("dependencies"), yaml)
        // false is the default, so writing it would be noise
        assertFalse(yaml.contains("has-open-classloader"), yaml)
    }

    @Test
    fun `uses kebab-case for has-open-classloader`(@TempDir tmp: Path) {
        val yaml = write(model(hasOpenClassloader = true), tmp)

        assertTrue(yaml.contains("has-open-classloader: true"), yaml)
    }

    @Test
    fun `writes load lowercase and always writes required and join-classpath`(@TempDir tmp: Path) {
        val yaml = write(
            model(
                pluginDependencies = listOf(
                    DependencyModel("Bar", LoadOrder.AFTER, required = false, joinClasspath = true),
                ),
            ),
            tmp,
        )

        assertTrue(yaml.contains("load: after"), yaml)
        assertTrue(yaml.contains("required: false"), yaml)
        assertTrue(yaml.contains("join-classpath: true"), yaml)
    }

    @Test
    fun `omits load when the order is OMIT but still writes the dependency`(@TempDir tmp: Path) {
        val yaml = write(
            model(
                bootstrapDependencies = listOf(
                    DependencyModel("Foo", LoadOrder.OMIT, required = true, joinClasspath = true),
                ),
            ),
            tmp,
        )

        assertTrue(yaml.contains("Foo"), yaml)
        assertFalse(yaml.contains("load:"), yaml)
        // Always emitted so the mapping is never empty - see ADR-0016 consequences.
        assertTrue(yaml.contains("required: true"), yaml)
        assertTrue(yaml.contains("join-classpath: true"), yaml)
    }

    @Test
    fun `separates the two dependency sections`(@TempDir tmp: Path) {
        val yaml = write(
            model(
                bootstrapDependencies = listOf(
                    DependencyModel("Foo", LoadOrder.BEFORE, required = true, joinClasspath = true),
                ),
                pluginDependencies = listOf(
                    DependencyModel("Bar", LoadOrder.AFTER, required = true, joinClasspath = true),
                ),
            ),
            tmp,
        )

        val bootstrapAt = yaml.indexOf("bootstrap:")
        val pluginAt = yaml.indexOf("plugin:")
        assertTrue(bootstrapAt >= 0, yaml)
        assertTrue(pluginAt > bootstrapAt, yaml)
        assertTrue(yaml.indexOf("Foo") in bootstrapAt..pluginAt, yaml)
        assertTrue(yaml.indexOf("Bar") > pluginAt, yaml)
        // ADR-0003 renamed Paper's `server` section to `plugin`.
        assertFalse(yaml.contains("server:"), yaml)
    }

    @Test
    fun `writes list-valued keys`(@TempDir tmp: Path) {
        val yaml = write(model(provides = listOf("Legacy", "Old")), tmp)

        assertTrue(yaml.contains("Legacy"), yaml)
        assertTrue(yaml.contains("Old"), yaml)
    }

    @Test
    fun `creates the parent directory if it is missing`(@TempDir tmp: Path) {
        val target = tmp.resolve("nested/deeper/mistra-plugin.yml")

        DescriptorWriter.write(model(), target)

        assertTrue(Files.exists(target), "expected $target to exist")
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*DescriptorWriterTest*' --console=plain`
Expected: FAIL — `DescriptorModel` and `DescriptorWriter` are unresolved.

- [ ] **Step 3: Write the model**

Create `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/DescriptorModel.kt`:

```kotlin
package dev.slne.mistra.gradle

import java.io.Serializable

/**
 * Mirrors `dev.slne.mistra.api.plugin.LoadOrder`. Deliberately duplicated rather
 * than depended upon — see ADR-0016.
 */
enum class LoadOrder { BEFORE, AFTER, OMIT }

/** One entry under `dependencies.bootstrap` or `dependencies.plugin`. ADR-0003. */
data class DependencyModel(
    val name: String,
    val load: LoadOrder,
    val required: Boolean,
    val joinClasspath: Boolean,
) : Serializable

/**
 * A flat, serializable snapshot of the `mistra { }` extension, taken at task
 * configuration time. The task holds this as an `@Input`, which is why it must be
 * `Serializable` with value equality — hence data classes rather than Gradle
 * `Property` types crossing the task boundary.
 */
data class DescriptorModel(
    val name: String,
    val version: String,
    val main: String,
    val bootstrapper: String?,
    val loader: String?,
    val provides: List<String>,
    val hasOpenClassloader: Boolean,
    val description: String?,
    val authors: List<String>,
    val contributors: List<String>,
    val website: String?,
    val prefix: String?,
    val bootstrapDependencies: List<DependencyModel>,
    val pluginDependencies: List<DependencyModel>,
) : Serializable
```

- [ ] **Step 4: Write the writer**

Create `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/DescriptorWriter.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.nio.file.Files
import java.nio.file.Path

/**
 * Writes ADR-0003's descriptor through the same Configurate library that
 * `DescriptorLoader` reads it with, so what is emitted is parseable by
 * construction. ADR-0016.
 */
object DescriptorWriter {

    fun write(model: DescriptorModel, target: Path) {
        target.parent?.let(Files::createDirectories)

        val loader = YamlConfigurationLoader.builder()
            .path(target)
            .nodeStyle(NodeStyle.BLOCK)
            .indent(2)
            .build()

        val root = loader.createNode()

        root.node("name").set(model.name)
        root.node("version").set(model.version)
        root.node("main").set(model.main)

        model.bootstrapper?.let { root.node("bootstrapper").set(it) }
        model.loader?.let { root.node("loader").set(it) }

        if (model.provides.isNotEmpty()) {
            root.node("provides").setList(String::class.java, model.provides)
        }
        // false is the ADR-0003 default; writing it would be noise.
        if (model.hasOpenClassloader) root.node("has-open-classloader").set(true)

        model.description?.let { root.node("description").set(it) }
        if (model.authors.isNotEmpty()) {
            root.node("authors").setList(String::class.java, model.authors)
        }
        if (model.contributors.isNotEmpty()) {
            root.node("contributors").setList(String::class.java, model.contributors)
        }
        model.website?.let { root.node("website").set(it) }
        model.prefix?.let { root.node("prefix").set(it) }

        if (model.bootstrapDependencies.isNotEmpty() || model.pluginDependencies.isNotEmpty()) {
            val dependencies = root.node("dependencies")
            writeSection(dependencies.node("bootstrap"), model.bootstrapDependencies)
            writeSection(dependencies.node("plugin"), model.pluginDependencies)
        }

        loader.save(root)
    }

    private fun writeSection(section: ConfigurationNode, dependencies: List<DependencyModel>) {
        dependencies.forEach { dependency ->
            val node = section.node(dependency.name)
            // Absent `load` means OMIT on the reading side, so only write a real order.
            if (dependency.load != LoadOrder.OMIT) {
                node.node("load").set(dependency.load.name.lowercase())
            }
            // Always written, even at their defaults: a dependency left entirely
            // default would otherwise be an empty mapping, which Configurate does
            // not reliably round-trip. ADR-0016.
            node.node("required").set(dependency.required)
            node.node("join-classpath").set(dependency.joinClasspath)
        }
    }
}
```

- [ ] **Step 5: Run the test to verify it passes**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*DescriptorWriterTest*' --console=plain`
Expected: PASS, 8 tests.

If `setList` or `nodeStyle` does not resolve, check the imports — `NodeStyle` is in `org.spongepowered.configurate.yaml`, not the core package.

- [ ] **Step 6: Commit**

```bash
git add mistra-plugin-gradle/src
git commit -m "feat(gradle): write the mistra-plugin.yml descriptor with Configurate"
```

---

## Task 5: The `mistra { }` extension, project defaults and resource wiring

**Files:**
- Create: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraPluginDescription.kt`
- Create: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/GenerateMistraPluginDescription.kt`
- Modify: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraPluginYmlPlugin.kt`
- Test: `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/PluginFunctionalTest.kt`

**Interfaces:**
- Consumes: `DescriptorModel`, `DependencyModel`, `LoadOrder`, `DescriptorWriter.write` from Task 4.
- Produces: extension type `MistraPluginDescription` registered under the name `mistra`; container element `MistraDependency` with `load: Property<LoadOrder>`, `required: Property<Boolean>`, `joinClasspath: Property<Boolean>`; task type `GenerateMistraPluginDescription` with `descriptor: Property<DescriptorModel>`, `outputDirectory: DirectoryProperty` and `companion object { const val DESCRIPTOR_NAME = "mistra-plugin.yml" }`. Task 6 adds validation into this task's action; Task 7 drives it end to end.

- [ ] **Step 1: Extend the functional test**

Replace `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/PluginFunctionalTest.kt` with:

```kotlin
package dev.slne.mistra.gradle

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PluginFunctionalTest {

    @Test
    fun `registers the generate task`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        val result = project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertEquals(
            TaskOutcome.SUCCESS,
            result.task(":generateMistraPluginDescription")?.outcome,
        )
        assertTrue(project.descriptorText().contains("main: com.acme.AcmePlugin"))
    }

    @Test
    fun `defaults name and version from the Gradle project`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "2.5.0"

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        val yaml = project.descriptorText()
        // rootProject.name is set to "test-plugin" by the fixture.
        assertTrue(yaml.contains("name: test-plugin"), yaml)
        assertTrue(yaml.contains("version: 2.5.0"), yaml)
    }

    @Test
    fun `explicit values win over project defaults`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "2.5.0"

            mistra {
                name = "Acme"
                version = "9.9.9"
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        val yaml = project.descriptorText()
        assertTrue(yaml.contains("name: Acme"), yaml)
        assertTrue(yaml.contains("version: 9.9.9"), yaml)
    }

    @Test
    fun `declares dependencies in both sections`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra {
                main = "com.acme.AcmePlugin"
                bootstrapDependencies {
                    register("Foo") { load = dev.slne.mistra.gradle.LoadOrder.BEFORE }
                }
                pluginDependencies {
                    register("Bar") {
                        load = dev.slne.mistra.gradle.LoadOrder.AFTER
                        required = false
                        joinClasspath = false
                    }
                }
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        val yaml = project.descriptorText()
        assertTrue(yaml.contains("load: before"), yaml)
        assertTrue(yaml.contains("load: after"), yaml)
        assertTrue(yaml.contains("required: false"), yaml)
        assertTrue(yaml.contains("join-classpath: false"), yaml)
    }

    @Test
    fun `packages the descriptor into the jar`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "1.0.0"

            mistra {
                name = "Acme"
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "jar",
        )

        val jar = tmp.resolve("build/libs/test-plugin-1.0.0.jar")
        assertTrue(Files.exists(jar), "expected a jar at $jar")

        ZipFile(jar.toFile()).use { zip ->
            val entry = zip.getEntry("mistra-plugin.yml")
            assertNotNull(entry, "mistra-plugin.yml is not at the jar root")
            val text = zip.getInputStream(entry).bufferedReader().readText()
            assertTrue(text.contains("main: com.acme.AcmePlugin"), text)
        }
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*PluginFunctionalTest*' --console=plain`
Expected: FAIL — the plugin still hits `TODO(...)`.

- [ ] **Step 3: Write the extension**

Create `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraPluginDescription.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.gradle.api.Action
import org.gradle.api.Named
import org.gradle.api.NamedDomainObjectContainer
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import javax.inject.Inject

/**
 * One entry in `bootstrapDependencies { }` or `pluginDependencies { }`.
 *
 * The three knobs are left unset rather than given conventions, and defaulted at
 * read time. That mirrors the server's own `DependencyEntry`, which stores
 * nullable fields and resolves `?: true` on read, and it sidesteps the fact that
 * Gradle's managed properties are not yet injected while an `init` block runs.
 */
abstract class MistraDependency(private val dependencyName: String) : Named {

    override fun getName(): String = dependencyName

    abstract val load: Property<LoadOrder>
    abstract val required: Property<Boolean>
    abstract val joinClasspath: Property<Boolean>

    internal fun toModel(): DependencyModel = DependencyModel(
        name = dependencyName,
        load = load.getOrElse(LoadOrder.OMIT),
        required = required.getOrElse(true),
        joinClasspath = joinClasspath.getOrElse(true),
    )
}

/** The `mistra { }` extension. Field set is ADR-0003's. */
abstract class MistraPluginDescription @Inject constructor(objects: ObjectFactory) {

    abstract val name: Property<String>
    abstract val version: Property<String>
    abstract val main: Property<String>
    abstract val bootstrapper: Property<String>
    abstract val loader: Property<String>
    abstract val provides: ListProperty<String>
    abstract val hasOpenClassloader: Property<Boolean>
    abstract val description: Property<String>
    abstract val authors: ListProperty<String>
    abstract val contributors: ListProperty<String>
    abstract val website: Property<String>
    abstract val prefix: Property<String>

    /** ADR-0003's two sections, kept apart rather than keyed by phase. */
    val bootstrapDependencies: NamedDomainObjectContainer<MistraDependency> =
        objects.domainObjectContainer(MistraDependency::class.java)

    val pluginDependencies: NamedDomainObjectContainer<MistraDependency> =
        objects.domainObjectContainer(MistraDependency::class.java)

    fun bootstrapDependencies(action: Action<NamedDomainObjectContainer<MistraDependency>>) {
        action.execute(bootstrapDependencies)
    }

    fun pluginDependencies(action: Action<NamedDomainObjectContainer<MistraDependency>>) {
        action.execute(pluginDependencies)
    }

    internal fun toModel(): DescriptorModel = DescriptorModel(
        name = name.getOrElse(""),
        version = version.getOrElse(""),
        main = main.getOrElse(""),
        bootstrapper = bootstrapper.orNull,
        loader = loader.orNull,
        provides = provides.getOrElse(emptyList()),
        hasOpenClassloader = hasOpenClassloader.getOrElse(false),
        description = description.orNull,
        authors = authors.getOrElse(emptyList()),
        contributors = contributors.getOrElse(emptyList()),
        website = website.orNull,
        prefix = prefix.orNull,
        bootstrapDependencies = bootstrapDependencies.map { it.toModel() },
        pluginDependencies = pluginDependencies.map { it.toModel() },
    )
}
```

- [ ] **Step 4: Write the task**

Create `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/GenerateMistraPluginDescription.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

/** Writes `mistra-plugin.yml` into [outputDirectory]. ADR-0016. */
abstract class GenerateMistraPluginDescription : DefaultTask() {

    @get:Input
    abstract val descriptor: Property<DescriptorModel>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val model = descriptor.get()
        val target = outputDirectory.file(DESCRIPTOR_NAME).get().asFile.toPath()
        DescriptorWriter.write(model, target)
    }

    companion object {
        /** Must match `DescriptorLoader.DESCRIPTOR_NAME` in mistra-server. */
        const val DESCRIPTOR_NAME = "mistra-plugin.yml"
    }
}
```

- [ ] **Step 5: Implement the plugin**

Replace `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraPluginYmlPlugin.kt` with:

```kotlin
package dev.slne.mistra.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType

/**
 * Generates `mistra-plugin.yml` from the Gradle build. ADR-0016.
 *
 * The descriptor schema is ADR-0003's. This plugin deliberately does NOT
 * implement plugin-yml's `libraries.json` generation: ADR-0005 rejected a
 * declarative library list outright — mistra plugins declare libraries
 * programmatically through a `loader:` class.
 */
class MistraPluginYmlPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // NOT named `description`: inside `tasks.register<T> { }` the task's own
        // `description` member would shadow it, and `description.toModel()` would
        // fail to compile against String?.
        val extension = project.extensions.create(
            EXTENSION_NAME,
            MistraPluginDescription::class.java,
        )

        // Lazy providers, not eager reads: a build script may set `version` after
        // the `plugins { }` block, which is the common case.
        extension.name.convention(project.provider { project.name })
        extension.version.convention(project.provider { project.version.toString() })
        extension.description.convention(project.provider { project.description })

        val outputDirectory = project.layout.buildDirectory.dir("generated/mistra-plugin-yml")

        val generate = project.tasks.register<GenerateMistraPluginDescription>(TASK_NAME) {
            group = "mistra"
            this.description = "Generates ${GenerateMistraPluginDescription.DESCRIPTOR_NAME}"
            descriptor.set(project.provider { extension.toModel() })
            this.outputDirectory.set(outputDirectory)
        }

        project.plugins.withType<JavaPlugin> {
            project.extensions.getByType<SourceSetContainer>()
                .named(SourceSet.MAIN_SOURCE_SET_NAME) {
                    // Wiring the task itself (not just its output directory) carries
                    // the task dependency, so `jar` generates the descriptor first.
                    resources.srcDir(generate)
                }
        }
    }

    companion object {
        const val EXTENSION_NAME = "mistra"
        const val TASK_NAME = "generateMistraPluginDescription"
    }
}
```

- [ ] **Step 6: Run the test to verify it passes**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*PluginFunctionalTest*' --console=plain`
Expected: PASS, 5 tests.

If `version: unspecified` appears where a real version was expected, the convention was written as an eager `project.version.toString()` rather than `project.provider { ... }` — the test build script sets `version` after the `plugins { }` block, so only the lazy form sees it.

- [ ] **Step 7: Run the whole module's tests**

Run: `./gradlew :mistra-plugin-gradle:test --console=plain`
Expected: PASS, 13 tests (8 writer + 5 functional).

- [ ] **Step 8: Commit**

```bash
git add mistra-plugin-gradle/src
git commit -m "feat(gradle): add the mistra DSL and wire generation into main resources"
```

---

## Task 6: ADR-0003 validation

**Files:**
- Create: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/InvalidPluginDescriptionException.kt`
- Create: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraDescriptorValidator.kt`
- Modify: `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/GenerateMistraPluginDescription.kt`
- Test: `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/MistraDescriptorValidatorTest.kt`
- Test: `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/PluginFunctionalTest.kt` (append two tests)

**Interfaces:**
- Consumes: `DescriptorModel`, `DependencyModel`, `LoadOrder` from Task 4.
- Produces: `class InvalidPluginDescriptionException(message: String) : RuntimeException(message)` and `object MistraDescriptorValidator { fun validate(model: DescriptorModel) }`. Task 7 asserts these fire in lockstep with the server's.

**Reference:** these rules are a deliberate copy of `mistra-server/src/main/kotlin/dev/slne/mistra/server/descriptor/NamespaceChecker.kt` and `PluginDescriptor.validate()`. Read both before writing this task, and keep the message wording identical so failures are recognisable across the two.

- [ ] **Step 1: Write the failing validator test**

Create `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/MistraDescriptorValidatorTest.kt`:

```kotlin
package dev.slne.mistra.gradle

import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MistraDescriptorValidatorTest {

    private fun model(
        name: String = "Acme",
        version: String = "1.0.0",
        main: String = "com.acme.AcmePlugin",
        bootstrapper: String? = null,
        loader: String? = null,
        provides: List<String> = emptyList(),
        bootstrapDependencies: List<DependencyModel> = emptyList(),
        pluginDependencies: List<DependencyModel> = emptyList(),
    ) = DescriptorModel(
        name = name,
        version = version,
        main = main,
        bootstrapper = bootstrapper,
        loader = loader,
        provides = provides,
        hasOpenClassloader = false,
        description = null,
        authors = emptyList(),
        contributors = emptyList(),
        website = null,
        prefix = null,
        bootstrapDependencies = bootstrapDependencies,
        pluginDependencies = pluginDependencies,
    )

    private fun dependency(name: String) =
        DependencyModel(name, LoadOrder.OMIT, required = true, joinClasspath = true)

    @Test
    fun `accepts a minimal valid descriptor`() {
        MistraDescriptorValidator.validate(model())
    }

    @Test
    fun `rejects a blank name`() {
        val error = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(name = ""))
        }
        assertTrue(error.message!!.contains("'name' is required"), error.message!!)
    }

    @Test
    fun `rejects a blank version`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(version = ""))
        }
    }

    @Test
    fun `rejects a blank main`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(main = ""))
        }
    }

    @Test
    fun `rejects the reserved names, case-insensitively`() {
        listOf("mistra", "Mistra", "MISTRA", "minestom", "Minestom").forEach { reserved ->
            val error = assertFailsWith<InvalidPluginDescriptionException>(
                "expected $reserved to be rejected",
            ) {
                MistraDescriptorValidator.validate(model(name = reserved))
            }
            assertTrue(error.message!!.contains("reserved"), error.message!!)
        }
    }

    @Test
    fun `rejects a name with a space`() {
        val error = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(name = "My Plugin"))
        }
        assertTrue(error.message!!.contains("no spaces"), error.message!!)
    }

    @Test
    fun `accepts the full legal name character set`() {
        MistraDescriptorValidator.validate(model(name = "My_Plugin.v2-beta"))
    }

    @Test
    fun `rejects a main class in a reserved namespace`() {
        listOf("dev.slne.mistra.Sneaky", "net.minestom.Sneaky").forEach { className ->
            val error = assertFailsWith<InvalidPluginDescriptionException>(
                "expected $className to be rejected",
            ) {
                MistraDescriptorValidator.validate(model(main = className))
            }
            assertTrue(error.message!!.contains("reserved namespace"), error.message!!)
        }
    }

    @Test
    fun `rejects a bootstrapper or loader in a reserved namespace`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(bootstrapper = "dev.slne.mistra.Boot"))
        }
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(loader = "net.minestom.Loader"))
        }
    }

    @Test
    fun `rejects a reserved provides alias`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(provides = listOf("mistra")))
        }
    }

    @Test
    fun `rejects a self-dependency in either section`() {
        val fromBootstrap = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(
                model(bootstrapDependencies = listOf(dependency("Acme"))),
            )
        }
        assertTrue(fromBootstrap.message!!.contains("dependency on itself"), fromBootstrap.message!!)

        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(
                model(pluginDependencies = listOf(dependency("Acme"))),
            )
        }
    }

    @Test
    fun `rejects a self-provides alias`() {
        val error = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(provides = listOf("Acme")))
        }
        assertTrue(error.message!!.contains("alias for itself"), error.message!!)
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*MistraDescriptorValidatorTest*' --console=plain`
Expected: FAIL — `MistraDescriptorValidator` is unresolved.

- [ ] **Step 3: Write the exception**

Create `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/InvalidPluginDescriptionException.kt`:

```kotlin
package dev.slne.mistra.gradle

/**
 * The build-time counterpart of the server's `InvalidDescriptorException`.
 * Extends RuntimeException so Gradle reports it as a task failure.
 */
class InvalidPluginDescriptionException(message: String) : RuntimeException(message)
```

- [ ] **Step 4: Write the validator**

Create `mistra-plugin-gradle/src/main/kotlin/dev/slne/mistra/gradle/MistraDescriptorValidator.kt`:

```kotlin
package dev.slne.mistra.gradle

/**
 * ADR-0003's rules, enforced at build time.
 *
 * DELIBERATE DUPLICATION of `NamespaceChecker` and `PluginDescriptor.validate()`
 * in mistra-server. ADR-0016 explains why this is copied rather than shared, and
 * `DescriptorParityTest` is what stops the two copies drifting. If you change a
 * rule here, change it there — and the parity test will tell you if you did not.
 */
object MistraDescriptorValidator {

    private val RESERVED_NAMES = setOf("mistra", "minestom")
    private val NAME_PATTERN = Regex("^[A-Za-z0-9_.-]+$")
    private val RESERVED_NAMESPACES = listOf("dev.slne.mistra.", "net.minestom.")

    fun validate(model: DescriptorModel) {
        if (model.name.isBlank()) throw InvalidPluginDescriptionException("'name' is required")
        if (model.version.isBlank()) throw InvalidPluginDescriptionException("'version' is required")
        if (model.main.isBlank()) throw InvalidPluginDescriptionException("'main' is required")

        validatePluginName(model.name)
        validateClassNamespace(model.main)
        model.bootstrapper?.let(::validateClassNamespace)
        model.loader?.let(::validateClassNamespace)

        model.provides.forEach(::validatePluginName)

        val declared = (model.bootstrapDependencies + model.pluginDependencies).map { it.name }
        if (model.name in declared) {
            throw InvalidPluginDescriptionException(
                "plugin '${model.name}' declares a dependency on itself",
            )
        }

        if (model.name in model.provides) {
            throw InvalidPluginDescriptionException(
                "plugin '${model.name}' declares a 'provides' alias for itself",
            )
        }
    }

    private fun validatePluginName(name: String) {
        if (name.lowercase() in RESERVED_NAMES) {
            throw InvalidPluginDescriptionException("plugin name '$name' is reserved")
        }
        if (!NAME_PATTERN.matches(name)) {
            throw InvalidPluginDescriptionException(
                "plugin name '$name' must match ${NAME_PATTERN.pattern} (no spaces)",
            )
        }
    }

    private fun validateClassNamespace(className: String) {
        if (RESERVED_NAMESPACES.any { className.startsWith(it) }) {
            throw InvalidPluginDescriptionException("class '$className' is in a reserved namespace")
        }
    }
}
```

- [ ] **Step 5: Run the test to verify it passes**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*MistraDescriptorValidatorTest*' --console=plain`
Expected: PASS, 12 tests.

- [ ] **Step 6: Call the validator from the task**

In `GenerateMistraPluginDescription.kt`, replace the body of `generate()` with:

```kotlin
    @TaskAction
    fun generate() {
        val model = descriptor.get()
        MistraDescriptorValidator.validate(model)
        val target = outputDirectory.file(DESCRIPTOR_NAME).get().asFile.toPath()
        DescriptorWriter.write(model, target)
    }
```

- [ ] **Step 7: Add functional tests proving the build actually fails**

Append these two tests inside the `PluginFunctionalTest` class:

```kotlin
    @Test
    fun `fails the build on a reserved plugin name`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        val result = project.buildAndFail(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra {
                name = "mistra"
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertTrue(
            result.output.contains("plugin name 'mistra' is reserved"),
            result.output,
        )
    }

    @Test
    fun `fails the build when main is missing`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        val result = project.buildAndFail(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra { }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertTrue(result.output.contains("'main' is required"), result.output)
    }
```

- [ ] **Step 8: Run the module's tests**

Run: `./gradlew :mistra-plugin-gradle:test --console=plain`
Expected: PASS, 27 tests (8 writer + 7 functional + 12 validator).

- [ ] **Step 9: Commit**

```bash
git add mistra-plugin-gradle/src
git commit -m "feat(gradle): enforce ADR-0003's descriptor rules at build time"
```

---

## Task 7: Round-trip parity against the real `DescriptorLoader`

This is the task that makes Task 6's duplication safe. It is load-bearing — ADR-0016 says so explicitly.

**Files:**
- Modify: `mistra-plugin-gradle/build.gradle.kts`
- Test: `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/DescriptorParityTest.kt`

**Interfaces:**
- Consumes: `TestProject` (Task 3), the plugin and task (Task 5), the validator (Task 6). From `mistra-server`: `dev.slne.mistra.server.descriptor.DescriptorLoader.load(jar: JarFile, source: Path): PluginMeta`, `DescriptorLoader.DESCRIPTOR_NAME`, and `dev.slne.mistra.server.descriptor.InvalidDescriptorException`. From `mistra-api`: `dev.slne.mistra.api.plugin.DependencyPhase` and `dev.slne.mistra.api.plugin.LoadOrder`.
- Produces: nothing consumed by later tasks.

- [ ] **Step 1: Add the test-only dependency**

In `mistra-plugin-gradle/build.gradle.kts`, add inside `dependencies { }`:

```kotlin
    // TEST ONLY. The Gradle plugin must never depend on the server or the API in
    // `main` — see ADR-0016. This is here so DescriptorParityTest can parse the
    // generated file with the *real* loader rather than a reimplementation.
    testImplementation(projects.mistraServer)
```

- [ ] **Step 2: Write the failing parity test**

Create `mistra-plugin-gradle/src/test/kotlin/dev/slne/mistra/gradle/DescriptorParityTest.kt`:

```kotlin
package dev.slne.mistra.gradle

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.descriptor.DescriptorLoader
import dev.slne.mistra.server.descriptor.InvalidDescriptorException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import dev.slne.mistra.api.plugin.LoadOrder as ApiLoadOrder

/**
 * The Gradle plugin duplicates ADR-0003's rules instead of sharing them with the
 * server (ADR-0016). These tests are what keeps the two copies honest: they run
 * the real generator, then the real `DescriptorLoader` and `validate()`.
 *
 * If you weaken or delete this file, the duplication becomes unguarded.
 */
class DescriptorParityTest {

    private fun buildJar(tmp: Path, projectVersion: String, mistraBlock: String): Path {
        val project = TestProject.create(tmp)
        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "$projectVersion"

            mistra {
                $mistraBlock
            }
            """.trimIndent(),
            "jar",
        )
        val jar = tmp.resolve("build/libs/test-plugin-$projectVersion.jar")
        assertTrue(Files.exists(jar), "expected a jar at $jar")
        return jar
    }

    @Test
    fun `the generated descriptor is named what the loader looks for`() {
        assertEquals(
            DescriptorLoader.DESCRIPTOR_NAME,
            GenerateMistraPluginDescription.DESCRIPTOR_NAME,
        )
    }

    @Test
    fun `a fully populated descriptor round-trips through the real loader`(@TempDir tmp: Path) {
        val jar = buildJar(
            tmp,
            "1.0.0",
            """
            name = "Acme"
            main = "com.acme.AcmePlugin"
            bootstrapper = "com.acme.AcmeBootstrap"
            loader = "com.acme.AcmeLoader"
            provides = listOf("Legacy")
            hasOpenClassloader = true
            description = "An acme plugin"
            authors = listOf("Wile E.")
            contributors = listOf("Road Runner")
            website = "https://acme.example"
            prefix = "ACME"
            bootstrapDependencies {
                register("Foo") { load = dev.slne.mistra.gradle.LoadOrder.BEFORE }
            }
            pluginDependencies {
                register("Bar") {
                    load = dev.slne.mistra.gradle.LoadOrder.AFTER
                    required = false
                    joinClasspath = false
                }
            }
            """.trimIndent(),
        )

        val meta = JarFile(jar.toFile()).use { DescriptorLoader.load(it, jar) }

        assertEquals("Acme", meta.name)
        assertEquals("1.0.0", meta.version)
        assertEquals("com.acme.AcmePlugin", meta.mainClass)
        assertEquals("com.acme.AcmeBootstrap", meta.bootstrapperClass)
        assertEquals("com.acme.AcmeLoader", meta.loaderClass)
        assertEquals(listOf("Legacy"), meta.provides)
        assertEquals(true, meta.hasOpenClassloader)
        assertEquals("An acme plugin", meta.description)
        assertEquals(listOf("Wile E."), meta.authors)
        assertEquals(listOf("Road Runner"), meta.contributors)
        assertEquals("https://acme.example", meta.website)
        assertEquals("ACME", meta.loggerPrefix)

        val foo = meta.dependencies(DependencyPhase.BOOTSTRAP).getValue("Foo")
        assertEquals(ApiLoadOrder.BEFORE, foo.load)
        assertEquals(true, foo.required)
        assertEquals(true, foo.joinClasspath)

        val bar = meta.dependencies(DependencyPhase.PLUGIN).getValue("Bar")
        assertEquals(ApiLoadOrder.AFTER, bar.load)
        assertEquals(false, bar.required)
        assertEquals(false, bar.joinClasspath)
    }

    @Test
    fun `a minimal descriptor round-trips and picks up the documented defaults`(@TempDir tmp: Path) {
        val jar = buildJar(
            tmp,
            "1.0.0",
            """
            name = "Acme"
            main = "com.acme.AcmePlugin"
            pluginDependencies {
                register("Bar") { }
            }
            """.trimIndent(),
        )

        val meta = JarFile(jar.toFile()).use { DescriptorLoader.load(it, jar) }

        assertEquals(emptyList(), meta.provides)
        assertEquals(false, meta.hasOpenClassloader)
        assertEquals(emptyMap(), meta.dependencies(DependencyPhase.BOOTSTRAP))

        // ADR-0003's sub-field defaults, resolved by the server, not written by us.
        val bar = meta.dependencies(DependencyPhase.PLUGIN).getValue("Bar")
        assertEquals(ApiLoadOrder.OMIT, bar.load)
        assertEquals(true, bar.required)
        assertEquals(true, bar.joinClasspath)
    }

    @Test
    fun `a version that looks numeric survives as a string`(@TempDir tmp: Path) {
        val jar = buildJar(
            tmp,
            "1.0",
            """
            name = "Acme"
            main = "com.acme.AcmePlugin"
            """.trimIndent(),
        )

        val meta = JarFile(jar.toFile()).use { DescriptorLoader.load(it, jar) }
        assertEquals("1.0", meta.version)
    }

    @Test
    fun `both sides reject a reserved plugin name`(@TempDir tmp: Path) {
        // The Gradle plugin refuses to generate it...
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(
                DescriptorModel(
                    name = "mistra",
                    version = "1.0.0",
                    main = "com.acme.AcmePlugin",
                    bootstrapper = null,
                    loader = null,
                    provides = emptyList(),
                    hasOpenClassloader = false,
                    description = null,
                    authors = emptyList(),
                    contributors = emptyList(),
                    website = null,
                    prefix = null,
                    bootstrapDependencies = emptyList(),
                    pluginDependencies = emptyList(),
                ),
            )
        }

        // ...and the server refuses to load a hand-written one.
        val jarPath = tmp.resolve("reserved.jar")
        writeJarWithDescriptor(
            jarPath,
            """
            name: mistra
            version: 1.0.0
            main: com.acme.AcmePlugin
            """.trimIndent(),
        )
        val error = assertFailsWith<InvalidDescriptorException> {
            JarFile(jarPath.toFile()).use { DescriptorLoader.load(it, jarPath) }
        }
        assertTrue(error.message!!.contains("reserved"), error.message!!)
    }

    private fun writeJarWithDescriptor(target: Path, descriptor: String) {
        ZipOutputStream(Files.newOutputStream(target)).use { zip ->
            zip.putNextEntry(ZipEntry(DescriptorLoader.DESCRIPTOR_NAME))
            zip.write(descriptor.toByteArray())
            zip.closeEntry()
        }
    }
}
```

- [ ] **Step 3: Run the test**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*DescriptorParityTest*' --console=plain`

Unlike the earlier tasks, this test may pass on its first run — a parity test's job is to *detect* divergence, not to drive new code. What matters is that you run it and read the result.

**If `a minimal descriptor round-trips` fails** with the `Bar` node missing or unparseable: the always-write rule for `required` / `join-classpath` in `DescriptorWriter.writeSection` was dropped or inverted. Restore it; ADR-0016 records why it exists.

**If `a version that looks numeric survives as a string` fails** with a type error: Configurate emitted `version: 1.0` unquoted and read it back as a double. Fix it in `DescriptorWriter` by forcing the scalar to a string — set the node with `model.version` already being a `String` is normally enough; if not, configure the loader's YAML options to quote scalars rather than changing the model type.

- [ ] **Step 4: Fix whatever the parity test caught, then re-run**

Run: `./gradlew :mistra-plugin-gradle:test --tests '*DescriptorParityTest*' --console=plain`
Expected: PASS, 5 tests.

- [ ] **Step 5: Run the full build**

Run: `./gradlew build --console=plain`
Expected: `BUILD SUCCESSFUL`, with all `mistra-plugin-gradle` tests green and `checkKotlinAbi` passing.

- [ ] **Step 6: Commit**

```bash
git add mistra-plugin-gradle
git commit -m "test(gradle): prove generated descriptors round-trip through the real loader"
```

---

## Task 8: The test workflow

**Files:**
- Create: `.github/workflows/test.yml`

**Interfaces:**
- Consumes: Task 2's `checkKotlinAbi` being part of `check`, hence part of `build`.
- Produces: nothing consumed by later tasks.

- [ ] **Step 1: Write the workflow**

Create `.github/workflows/test.yml`:

```yaml
name: Test

on:
  pull_request:
  push:
    branches:
      - main

jobs:
  test:
    name: Build and check
    runs-on: self-hosted

    steps:
      - name: Check out repository
        uses: actions/checkout@v5
        with:
          fetch-depth: 0

      - name: Set up JDK
        uses: actions/setup-java@v5
        with:
          distribution: "graalvm"
          java-version: "25"

      - name: Set up Gradle
        uses: gradle/actions/setup-gradle@v5

      - name: Make gradlew executable
        run: chmod +x ./gradlew

      # `build` depends on `check`, which depends on `test` and on
      # `checkKotlinAbi`. One task covers unit tests, the Gradle plugin's
      # TestKit tests and the mistra-api ABI reference dump.
      #
      # If this step fails on the ABI check, the public API of mistra-api
      # changed: run `./gradlew updateKotlinAbi` locally, review the diff in
      # mistra-api/api/mistra-api.api, and commit it.
      - name: Build and check
        run: ./gradlew build --no-scan --stacktrace
```

- [ ] **Step 2: Verify the workflow parses and has the shape you intended**

Run:

```bash
python - <<'PY'
import yaml
wf = yaml.safe_load(open('.github/workflows/test.yml'))
# PyYAML parses the bare key `on` as the boolean True - YAML 1.1 legacy.
triggers = wf.get('on', wf.get(True))
assert 'pull_request' in triggers, triggers
assert triggers['push']['branches'] == ['main'], triggers
job = wf['jobs']['test']
assert job['runs-on'] == 'self-hosted', job['runs-on']
steps = job['steps']
assert steps[1]['with']['java-version'] == '25', steps[1]
assert steps[1]['with']['distribution'] == 'graalvm', steps[1]
assert any('./gradlew build' in s.get('run', '') for s in steps), steps
print('test.yml OK')
PY
```

Expected: `test.yml OK`.

- [ ] **Step 3: Verify the command the workflow runs actually works**

Run: `./gradlew build --no-scan --stacktrace --console=plain`
Expected: `BUILD SUCCESSFUL`. This is the point of the step — a workflow is only as good as the command it invokes.

- [ ] **Step 4: Commit**

```bash
git add .github/workflows/test.yml
git commit -m "ci: build and check on pull requests and pushes to main"
```

---

## Task 9: The publish and release workflow

**Files:**
- Create: `.github/workflows/publish.yml`

**Interfaces:**
- Consumes: Task 1's `version`/`snapshot` properties and reposilite repository; Task 2's ABI check; the `mistra.jar` produced by `:mistra-server:shadowJar`.
- Produces: nothing consumed by later tasks.

**Secrets required on the repository:** `SLNE_RELEASES_REPO_USERNAME`, `SLNE_RELEASES_REPO_PASSWORD`. These are org-level in SLNE-Development; if the publish step 401s, that is the first thing to check.

- [ ] **Step 1: Write the workflow**

Create `.github/workflows/publish.yml`:

```yaml
name: Publish

on:
  push:
    branches:
      - version/*
  workflow_dispatch:

permissions:
  contents: write

env:
  SLNE_RELEASES_REPO_USERNAME: ${{ secrets.SLNE_RELEASES_REPO_USERNAME }}
  SLNE_RELEASES_REPO_PASSWORD: ${{ secrets.SLNE_RELEASES_REPO_PASSWORD }}

jobs:
  publish:
    name: Build, publish and release
    runs-on: self-hosted

    steps:
      - name: Check out repository
        uses: actions/checkout@v5
        with:
          fetch-depth: 0

      - name: Set up JDK
        uses: actions/setup-java@v5
        with:
          distribution: "graalvm"
          java-version: "25"

      - name: Set up Gradle
        uses: gradle/actions/setup-gradle@v5

      - name: Make gradlew executable
        run: chmod +x ./gradlew

      # Deliberately BEFORE publishing. The org's shared workflow
      # (surf-workflows/build-publish-release-gradle.yml) publishes without ever
      # running a test task; owning this file locally is what buys us this step.
      # See ADR-0015.
      - name: Build, test and validate ABI
        run: ./gradlew build --no-scan --stacktrace

      - name: Build the server fat jar
        run: ./gradlew :mistra-server:shadowJar --no-scan --stacktrace

      - name: Publish Maven artifacts
        run: ./gradlew publish --no-scan --stacktrace

      - name: Read project version
        shell: bash
        run: |
          VERSION=$(./gradlew properties --quiet --no-scan | awk '/^version:/ { print $2; exit }')

          if [ -z "$VERSION" ] || [ "$VERSION" = "unspecified" ]; then
            echo "Could not determine project version from Gradle properties." >&2
            exit 1
          fi

          # The root build already appends -SNAPSHOT when snapshot=true, so the
          # printed version is the real one - no reconstruction needed.
          if [[ "$VERSION" == *SNAPSHOT* ]]; then
            echo "PRERELEASE=true" >> "$GITHUB_ENV"
            echo "MAKE_LATEST=false" >> "$GITHUB_ENV"
          else
            echo "PRERELEASE=false" >> "$GITHUB_ENV"
            echo "MAKE_LATEST=true" >> "$GITHUB_ENV"
          fi

          echo "VERSION=$VERSION" >> "$GITHUB_ENV"

      - name: Verify the fat jar exists
        shell: bash
        run: |
          JAR=mistra-server/build/libs/mistra.jar

          if [ ! -f "$JAR" ]; then
            echo "Expected the shaded server jar at $JAR but it is missing." >&2
            ls -la mistra-server/build/libs/ || true
            exit 1
          fi

          echo "Release asset: $JAR ($(du -h "$JAR" | cut -f1))"

      - name: Create GitHub Release
        uses: softprops/action-gh-release@v2
        with:
          tag_name: v${{ env.VERSION }}
          name: Release ${{ env.VERSION }}
          draft: false
          prerelease: ${{ env.PRERELEASE }}
          make_latest: ${{ env.MAKE_LATEST }}
          files: mistra-server/build/libs/mistra.jar
          generate_release_notes: true
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
```

- [ ] **Step 2: Verify the workflow parses and has the shape you intended**

Run:

```bash
python - <<'PY'
import yaml
wf = yaml.safe_load(open('.github/workflows/publish.yml'))
triggers = wf.get('on', wf.get(True))
assert triggers['push']['branches'] == ['version/*'], triggers
assert 'workflow_dispatch' in triggers, triggers
assert wf['permissions']['contents'] == 'write', wf['permissions']
env = wf['env']
assert 'SLNE_RELEASES_REPO_USERNAME' in env and 'SLNE_RELEASES_REPO_PASSWORD' in env, env
job = wf['jobs']['publish']
assert job['runs-on'] == 'self-hosted', job['runs-on']
runs = [s.get('run', '') for s in job['steps']]
build_at = next(i for i, r in enumerate(runs) if './gradlew build' in r)
publish_at = next(i for i, r in enumerate(runs) if './gradlew publish' in r)
assert build_at < publish_at, 'tests must run before publishing'
assert any('shadowJar' in r for r in runs), runs
release = job['steps'][-1]
assert release['uses'].startswith('softprops/action-gh-release'), release
assert release['with']['files'] == 'mistra-server/build/libs/mistra.jar', release['with']
print('publish.yml OK - build at step %d, publish at step %d' % (build_at, publish_at))
PY
```

Expected: `publish.yml OK` with the build index lower than the publish index.

- [ ] **Step 3: Verify the fat jar path the workflow asserts on is real**

Run: `./gradlew :mistra-server:shadowJar --console=plain -q && ls -la mistra-server/build/libs/mistra.jar`
Expected: the file exists. If the name differs, fix the workflow's `files:` and its verification step — not the jar. ADR-0001 fixes the name.

- [ ] **Step 4: Verify the version read works exactly as the workflow does it**

Run: `./gradlew properties --quiet --no-scan | awk '/^version:/ { print $2; exit }'`
Expected: `0.1.0` — not `unspecified`, not empty.

- [ ] **Step 5: Commit**

```bash
git add .github/workflows/publish.yml
git commit -m "ci: publish to reposilite and release the server fat jar"
```

---

## Task 10: Final verification

**Files:** none — this task only verifies.

**Interfaces:**
- Consumes: everything from Tasks 1-9.
- Produces: nothing.

- [ ] **Step 1: Clean build from scratch**

Run: `./gradlew clean build --console=plain`
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 2: Confirm every publication has correct coordinates**

Run:

```bash
./gradlew :mistra-api:publishToMavenLocal :mistra-plugin-gradle:publishToMavenLocal -q --console=plain
find ~/.m2/repository/dev/slne/mistra -name "*.jar" -o -name "*.pom" | sort
```

Expected: artifacts under `dev/slne/mistra/mistra-api/0.1.0/` (jar, sources jar, pom) and `dev/slne/mistra/mistra-plugin-gradle/0.1.0/`, plus the marker under `dev/slne/mistra/plugin-yml/`. Nothing under a bare `mistra/` group, nothing at version `unspecified`.

- [ ] **Step 3: Confirm the ABI dump is committed and current**

Run: `./gradlew checkKotlinAbi --console=plain && git status --short mistra-api/api/`
Expected: `BUILD SUCCESSFUL` and no output from `git status` — the committed dump matches the built API.

- [ ] **Step 4: Confirm nothing leaked into the plugin's main classpath**

Run: `./gradlew :mistra-plugin-gradle:dependencies --configuration runtimeClasspath --console=plain | grep -E "mistra-(api|server)"`
Expected: **no output.** ADR-0016 requires the Gradle plugin to depend on neither in `main`. If either appears, the dependency from Task 7 Step 1 was written as `implementation` rather than `testImplementation`.

- [ ] **Step 5: Review the full diff**

Run: `git log --oneline a48548a..HEAD` and `git diff a48548a..HEAD --stat`
(There is no `main` branch in this repo; `a48548a` is the commit this work started from.)
Expected: nine commits, touching only the files listed in this plan's File Structure section.

- [ ] **Step 6: Commit anything outstanding**

If Steps 1-5 produced no changes, there is nothing to commit and this task is done.
