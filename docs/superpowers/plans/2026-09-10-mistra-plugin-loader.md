# mistra Plugin Loader Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
>
> Do **not** use superpowers:subagent-driven-development — the user's global instructions forbid it.
> Do **not** create a git worktree — the user's global instructions forbid worktrees. Work directly in the current checkout.

**Goal:** Build `mistra`, a Kotlin plugin loader that is the entrypoint to a Minestom server, giving each plugin an isolated-but-combinable classloader in the style of PaperMC.

**Architecture:** Two Gradle modules. `mistra-api` is what plugins compile against: lifecycle hooks, a per-plugin coroutine scope, a per-plugin event registry, and the library-loader API. `mistra-server` contains the loader (classloaders, classloader groups, discovery pipeline, dependency graphs, descriptor parsing, Maven library resolution, the phase engine) plus `main()`, and shadows to a runnable `mistra.jar`. Each plugin gets a `URLClassLoader` over its own jar with the app classloader as JVM parent, a sibling library loader, and a group of peer loaders it may delegate to — where group delegation is capped at one hop so circular dependency graphs cannot loop.

**Tech Stack:** Kotlin 2.4.10 (JVM toolchain 25), Minestom, kotlinx.coroutines, Configurate (YAML), Eclipse Aether / maven-resolver, Guava `common.graph`, Log4j2 + TerminalConsoleAppender, JUnit 5, Gradle with Shadow.

**Spec:** `docs/adr/` — 14 ADRs plus `docs/adr/README.md` (index and one-page sequence diagram). Read `README.md` first, then the ADR cited by each task. The ADRs are the spec; this plan argues from them.

## Global Constraints

- **JVM toolchain 25** for every module. This is Minestom's floor (it targets release 25 and ships as JPMS module `net.minestom.server`), not a preference. [ADR-0014]
- **Kotlin 2.4.10**, **kotlinx-coroutines 1.10.2**, **Minestom `net.minestom:minestom:2026.08.28-26.2`**. [ADR-0014]
- **Root package is `dev.slne.mistra`.** `mistra-api` uses `dev.slne.mistra.api.*`; `mistra-server` uses `dev.slne.mistra.server.*`.
- **`mistra-api` declares every third-party dependency as `compileOnlyApi`.** It exposes Minestom/coroutines/Adventure/Aether types without bundling them; `mistra-server` supplies them at runtime. [ADR-0002]
- **No runtime plugin unload.** Classloaders live for the server's lifetime and are closed at shutdown. Do not add unload APIs, reference counting, or group invalidation. [ADR-0011]
- **Descriptor keys are kebab-case** (`has-open-classloader`, `join-classpath`). Dependency sections are `bootstrap` and `plugin` — *not* Paper's `server`. [ADR-0003]
- **Four lifecycle hooks only:** `bootstrap` (on `MistraBootstrap`), `onInit`, `onStart`, `onStop` (on `MistraPlugin`). All `suspend`, all optional overrides. Do not add `before*`/`after*` hooks. [ADR-0006]
- **`onStop` runs before `MinecraftServer.stopCleanly()`.** `stopCleanly()` shuts the scheduler down first, so a stop hook running after it could not use the tick dispatcher. [ADR-0006]
- **Not in v1:** plugin config handling, service registry, command wrapper, permissions. Do not add them. [ADR-0013]
- **Every task ends with a commit.** Conventional-commit prefixes (`feat:`, `test:`, `chore:`, `docs:`).

---

## File Structure

### `mistra-api/src/main/kotlin/dev/slne/mistra/api/`

| File | Responsibility |
|---|---|
| `plugin/PluginMeta.kt` | Read-only view of a parsed descriptor: `PluginMeta`, `DependencyPhase`, `DependencyInfo`, `LoadOrder` |
| `plugin/MistraPlugin.kt` | Abstract plugin base: the three plugin hooks, context-backed accessors, `CoroutineScope` |
| `plugin/MistraBootstrap.kt` | `bootstrap` hook + optional `createPlugin` factory |
| `plugin/BootstrapContext.kt` | What a bootstrapper is handed |
| `plugin/PluginContext.kt` | `@ApiStatus.Internal` bundle the server injects into a `MistraPlugin` |
| `plugin/ServerConfigView.kt` | Read-only server config exposed to bootstrappers |
| `plugin/loader/MistraPluginLoader.kt` | The `loader:` hook interface |
| `plugin/loader/MistraClasspathBuilder.kt` | Collects `ClassPathLibrary` declarations |
| `plugin/loader/ClassPathLibrary.kt` | `ClassPathLibrary`, `LibraryStore`, `LibraryLoadingException` |
| `plugin/loader/library/JarLibrary.kt` | A single on-disk jar |
| `plugin/loader/library/MavenLibraryResolver.kt` | Transitive Maven resolution via Aether |
| `coroutine/MistraDispatchers.kt` | `Tick`, `TickEnd`, `IO` dispatchers + `Delay` bridge |
| `event/PluginEventRegistry.kt` | Per-plugin listener registration + `listen` reified extension |
| `event/EventRegistrar.kt` | `fun interface` registration convention |

### `mistra-server/src/main/kotlin/dev/slne/mistra/server/`

| File | Responsibility |
|---|---|
| `descriptor/PluginDescriptor.kt` | Configurate-serializable descriptor + `PluginMeta` impl |
| `descriptor/DescriptorLoader.kt` | Read `mistra-plugin.yml` from a `JarFile`, validate |
| `descriptor/NamespaceChecker.kt` | Reserved names and reserved class namespaces |
| `graph/DependencyGraph.kt` | Visibility graph, reachability queries |
| `graph/LoadOrderGraph.kt` | Load-order graph construction |
| `graph/TopologicalSorter.kt` | Kahn's algorithm, `GraphCycleException` |
| `graph/CycleBreaker.kt` | Johnson simple-cycle enumeration + deterministic edge removal |
| `classloader/ConfiguredPluginClassLoader.kt` | The 4-arg `loadClass` contract |
| `classloader/SimplePluginClassLoader.kt` | Jar reading, package sealing, `CodeSource` |
| `classloader/MistraPluginClassLoader.kt` | Adds library sibling + group delegation |
| `classloader/group/PluginClassLoaderGroup.kt` | Group contract + `ClassLoaderAccess` |
| `classloader/group/SimpleListClassLoaderGroup.kt` | Shared delegation loop |
| `classloader/group/StaticClassLoaderGroup.kt` | Frozen, access-filtered peer list |
| `classloader/group/GlobalClassLoaderGroup.kt` | Open group for `has-open-classloader` |
| `classloader/group/LockingClassLoaderGroup.kt` | Thread-safety decorator |
| `classloader/MistraClassLoaderStorage.kt` | Owns all groups; registration + rebuild |
| `library/ClasspathBuilderImpl.kt` | `MistraClasspathBuilder` + `LibraryStore` impls |
| `discovery/PluginProvider.kt` | One discovered plugin: meta, loaders, instances |
| `discovery/PluginDiscovery.kt` | Scan dir → jars → providers, sorted filename order |
| `lifecycle/PhaseEngine.kt` | Runs the four hooks, phase-major, dependency order |
| `lifecycle/PluginRegistry.kt` | Resolved plugins, disable cascade, teardown |
| `config/ServerConfig.kt` | Config model |
| `config/ConfigResolver.kt` | defaults < server.yml < env < sysprops < CLI |
| `MistraServer.kt` | Boot orchestration |
| `Main.kt` | `main()` |

### Test fixtures

`test-plugins/` is a Gradle subproject producing several tiny plugin jars from separate source sets. `mistra-server`'s tests receive their paths through a system property. Real jars are the only honest way to test classloader isolation.

---

### Task 1: Gradle skeleton

Builds the two modules, the version catalog and the test-fixture project. Nothing else can be tested until this compiles.

**Files:**
- Create: `settings.gradle.kts`
- Create: `gradle/libs.versions.toml`
- Create: `build.gradle.kts`
- Create: `mistra-api/build.gradle.kts`
- Create: `mistra-server/build.gradle.kts`
- Create: `gradle.properties`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/BuildSmokeTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces: modules `:mistra-api` and `:mistra-server`; version catalog accessors `libs.minestom`, `libs.coroutines.core`, `libs.configurate.yaml`, `libs.bundles.resolver`, `libs.guava`, `libs.bundles.log4j`, `libs.adventure.logger`, `libs.junit.jupiter`.

- [ ] **Step 1: Write `gradle/libs.versions.toml`**

```toml
[versions]
kotlin = "2.4.10"
minestom = "2026.08.28-26.2"
coroutines = "1.10.2"
configurate = "4.2.0"
# Keep every maven-resolver-* artifact on ONE line. 2.0.x exists but is alpha,
# and mixing 1.9.x with 2.0.x fails at runtime, not at resolution time.
resolver = "1.9.27"
maven = "3.9.16"
guava = "33.4.8-jre"
junit = "5.12.2"
log4j = "2.26.0"
tca = "1.3.0"
adventure = "4.23.0"
shadow = "9.6.1"

[libraries]
minestom = { module = "net.minestom:minestom", version.ref = "minestom" }
coroutines-core = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version.ref = "coroutines" }
coroutines-test = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-test", version.ref = "coroutines" }
configurate-yaml = { module = "org.spongepowered:configurate-yaml", version.ref = "configurate" }
configurate-kotlin = { module = "org.spongepowered:configurate-extra-kotlin", version.ref = "configurate" }
resolver-supplier = { module = "org.apache.maven.resolver:maven-resolver-supplier", version.ref = "resolver" }
resolver-connector = { module = "org.apache.maven.resolver:maven-resolver-connector-basic", version.ref = "resolver" }
resolver-transport = { module = "org.apache.maven.resolver:maven-resolver-transport-http", version.ref = "resolver" }
maven-resolver-provider = { module = "org.apache.maven:maven-resolver-provider", version.ref = "maven" }
guava = { module = "com.google.guava:guava", version.ref = "guava" }
log4j-core = { module = "org.apache.logging.log4j:log4j-core", version.ref = "log4j" }
log4j-slf4j = { module = "org.apache.logging.log4j:log4j-slf4j2-impl", version.ref = "log4j" }
terminalconsoleappender = { module = "net.minecrell:terminalconsoleappender", version.ref = "tca" }
adventure-logger = { module = "net.kyori:adventure-text-logger-slf4j", version.ref = "adventure" }
junit-jupiter = { module = "org.junit.jupiter:junit-jupiter", version.ref = "junit" }
junit-launcher = { module = "org.junit.platform:junit-platform-launcher" }

[bundles]
resolver = ["resolver-supplier", "resolver-connector", "resolver-transport", "maven-resolver-provider"]
log4j = ["log4j-core", "log4j-slf4j", "terminalconsoleappender"]

[plugins]
kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }
shadow = { id = "com.gradleup.shadow", version.ref = "shadow" }
```

- [ ] **Step 2: Write `settings.gradle.kts` and `gradle.properties`**

```kotlin
// settings.gradle.kts
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "mistra"

include("mistra-api")
include("mistra-server")
include("test-plugins")
```

```properties
# gradle.properties
org.gradle.parallel=true
org.gradle.caching=true
kotlin.code.style=official
```

- [ ] **Step 3: Write the root and module build files**

```kotlin
// build.gradle.kts
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
}

group = "dev.slne.mistra"
version = "0.1.0-SNAPSHOT"

subprojects {
    repositories { mavenCentral() }

    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(25)
        }
    }

    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}
```

```kotlin
// mistra-api/build.gradle.kts
plugins {
    `java-library`
    `maven-publish`
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    // ADR-0002: the API module exposes these types without bundling them.
    compileOnlyApi(libs.minestom)
    compileOnlyApi(libs.coroutines.core)
    compileOnlyApi(libs.adventure.logger)
    compileOnlyApi(libs.bundles.resolver)
}

publishing {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}
```

```kotlin
// mistra-server/build.gradle.kts
plugins {
    application
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

dependencies {
    api(projects.mistraApi)
    implementation(libs.minestom)
    implementation(libs.coroutines.core)
    implementation(libs.configurate.yaml)
    implementation(libs.configurate.kotlin)
    implementation(libs.bundles.resolver)
    implementation(libs.guava)
    implementation(libs.bundles.log4j)
    implementation(libs.adventure.logger)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.coroutines.test)
    testRuntimeOnly(libs.junit.launcher)
}

application { mainClass = "dev.slne.mistra.server.MainKt" }

tasks.shadowJar {
    archiveFileName = "mistra.jar"
    mergeServiceFiles()
    manifest { attributes("Main-Class" to "dev.slne.mistra.server.MainKt", "Multi-Release" to "true") }
}
```

`test-plugins/build.gradle.kts` is written in Task 6, where the fixtures are first needed. For now create the directory with an empty build file so `settings.gradle.kts` resolves:

```kotlin
// test-plugins/build.gradle.kts
// Populated in Task 6.
```

- [ ] **Step 4: Write the smoke test**

```kotlin
package dev.slne.mistra.server

import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class BuildSmokeTest {
    @Test
    fun `runs on java 25 or newer`() {
        val major = Runtime.version().feature()
        assertTrue(major >= 25, "expected Java 25+, got $major")
    }
}
```

Add `testImplementation(kotlin("test"))` to `mistra-server/build.gradle.kts` so `kotlin.test` assertions are available.

- [ ] **Step 5: Run the build**

Run: `./gradlew build`
Expected: PASS. If any dependency fails to resolve, the version in `libs.versions.toml` is wrong for the current date — find the real latest stable on `repo1.maven.org` and fix the catalog. Do not proceed with an unresolved dependency.

- [ ] **Step 6: Commit**

```bash
git add settings.gradle.kts gradle.properties build.gradle.kts gradle/libs.versions.toml mistra-api mistra-server test-plugins
git commit -m "chore: gradle skeleton with mistra-api and mistra-server modules"
```

---

### Task 2: Descriptor model and parsing

Turns `mistra-plugin.yml` into a validated `PluginMeta`. Everything downstream reads this.

**Files:**
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/PluginMeta.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/descriptor/PluginDescriptor.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/descriptor/NamespaceChecker.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/descriptor/DescriptorLoader.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/descriptor/DescriptorLoaderTest.kt`

**Interfaces:**
- Consumes: Task 1's modules.
- Produces:
  - `dev.slne.mistra.api.plugin.PluginMeta` — `name`, `version`, `mainClass`, `bootstrapperClass: String?`, `loaderClass: String?`, `provides: List<String>`, `hasOpenClassloader: Boolean`, `description: String?`, `authors: List<String>`, `contributors: List<String>`, `website: String?`, `loggerPrefix: String?`, `fun dependencies(phase: DependencyPhase): Map<String, DependencyInfo>`
  - `enum class DependencyPhase { BOOTSTRAP, PLUGIN }`
  - `interface DependencyInfo { val load: LoadOrder; val required: Boolean; val joinClasspath: Boolean }`
  - `enum class LoadOrder { BEFORE, AFTER, OMIT }`
  - `object DescriptorLoader { fun load(jar: JarFile, source: Path): PluginMeta }` — throws `InvalidDescriptorException`
  - `class InvalidDescriptorException(message: String) : Exception`
  - `object NamespaceChecker { fun validatePluginName(name: String); fun validateClassNamespace(className: String); fun isReservedForLoading(className: String): Boolean }`

- [ ] **Step 1: Write the API-side model**

```kotlin
package dev.slne.mistra.api.plugin

/** Which lifecycle phase a dependency block applies to. See ADR-0003, ADR-0007. */
enum class DependencyPhase { BOOTSTRAP, PLUGIN }

/** Whether the *dependency* loads before or after the declaring plugin. */
enum class LoadOrder { BEFORE, AFTER, OMIT }

interface DependencyInfo {
    val load: LoadOrder
    /** A missing required dependency disables the declaring plugin. ADR-0007. */
    val required: Boolean
    /** Whether this dependency joins the declaring plugin's classloader group. ADR-0004. */
    val joinClasspath: Boolean
}

/** Read-only view of a parsed `mistra-plugin.yml`. */
interface PluginMeta {
    val name: String
    val version: String
    val mainClass: String
    val bootstrapperClass: String?
    val loaderClass: String?
    val provides: List<String>
    val hasOpenClassloader: Boolean
    val description: String?
    val authors: List<String>
    val contributors: List<String>
    val website: String?
    val loggerPrefix: String?

    fun dependencies(phase: DependencyPhase): Map<String, DependencyInfo>

    val displayName: String get() = "$name v$version"
}
```

- [ ] **Step 2: Write the failing test**

```kotlin
package dev.slne.mistra.server.descriptor

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.io.path.outputStream
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DescriptorLoaderTest {

    /** Writes a jar containing only the given descriptor text. */
    private fun jarWith(dir: Path, yaml: String?): JarFile {
        val path = dir.resolve("plugin-${System.nanoTime()}.jar")
        java.util.jar.JarOutputStream(path.outputStream()).use { out ->
            if (yaml != null) {
                out.putNextEntry(java.util.zip.ZipEntry("mistra-plugin.yml"))
                out.write(yaml.toByteArray())
                out.closeEntry()
            }
        }
        return JarFile(path.toFile())
    }

    @Test
    fun `parses a full descriptor`(@TempDir dir: Path) {
        val jar = jarWith(dir, """
            name: Alpha
            version: 1.2.3
            main: com.acme.Alpha
            bootstrapper: com.acme.AlphaBootstrap
            loader: com.acme.AlphaLoader
            provides: [Legacy]
            has-open-classloader: true
            description: a test plugin
            authors: [ada, grace]
            website: https://example.invalid
            prefix: ALPHA
            dependencies:
              bootstrap:
                Beta: { load: before, required: true, join-classpath: false }
              plugin:
                Gamma: { load: after }
        """.trimIndent())

        val meta = DescriptorLoader.load(jar, dir)

        assertEquals("Alpha", meta.name)
        assertEquals("1.2.3", meta.version)
        assertEquals("com.acme.Alpha", meta.mainClass)
        assertEquals("com.acme.AlphaBootstrap", meta.bootstrapperClass)
        assertEquals("com.acme.AlphaLoader", meta.loaderClass)
        assertEquals(listOf("Legacy"), meta.provides)
        assertTrue(meta.hasOpenClassloader)
        assertEquals(listOf("ada", "grace"), meta.authors)
        assertEquals("ALPHA", meta.loggerPrefix)

        val boot = meta.dependencies(DependencyPhase.BOOTSTRAP).getValue("Beta")
        assertEquals(LoadOrder.BEFORE, boot.load)
        assertTrue(boot.required)
        assertEquals(false, boot.joinClasspath)

        val plug = meta.dependencies(DependencyPhase.PLUGIN).getValue("Gamma")
        assertEquals(LoadOrder.AFTER, plug.load)
        assertTrue(plug.required, "required defaults to true")
        assertTrue(plug.joinClasspath, "join-classpath defaults to true")
    }

    @Test
    fun `applies defaults for optional fields`(@TempDir dir: Path) {
        val jar = jarWith(dir, """
            name: Minimal
            version: 1.0.0
            main: com.acme.Minimal
        """.trimIndent())

        val meta = DescriptorLoader.load(jar, dir)

        assertNull(meta.bootstrapperClass)
        assertNull(meta.loaderClass)
        assertEquals(emptyList(), meta.provides)
        assertEquals(false, meta.hasOpenClassloader)
        assertTrue(meta.dependencies(DependencyPhase.PLUGIN).isEmpty())
    }

    @Test
    fun `rejects a jar with no descriptor`(@TempDir dir: Path) {
        assertThrows<InvalidDescriptorException> { DescriptorLoader.load(jarWith(dir, null), dir) }
    }

    @Test
    fun `rejects a reserved plugin name`(@TempDir dir: Path) {
        val jar = jarWith(dir, "name: Minestom\nversion: 1.0.0\nmain: com.acme.X")
        val ex = assertThrows<InvalidDescriptorException> { DescriptorLoader.load(jar, dir) }
        assertTrue(ex.message!!.contains("reserved"), ex.message)
    }

    @Test
    fun `rejects a name with illegal characters`(@TempDir dir: Path) {
        val jar = jarWith(dir, "name: My Plugin\nversion: 1.0.0\nmain: com.acme.X")
        assertThrows<InvalidDescriptorException> { DescriptorLoader.load(jar, dir) }
    }

    @Test
    fun `rejects a main class in a reserved namespace`(@TempDir dir: Path) {
        val jar = jarWith(dir, "name: Alpha\nversion: 1.0.0\nmain: net.minestom.server.Sneaky")
        val ex = assertThrows<InvalidDescriptorException> { DescriptorLoader.load(jar, dir) }
        assertTrue(ex.message!!.contains("namespace"), ex.message)
    }

    @Test
    fun `rejects a missing required field`(@TempDir dir: Path) {
        val jar = jarWith(dir, "name: Alpha\nversion: 1.0.0")
        assertThrows<InvalidDescriptorException> { DescriptorLoader.load(jar, dir) }
    }
}
```

- [ ] **Step 2b: Run the test to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*DescriptorLoaderTest*'`
Expected: FAIL — `DescriptorLoader` unresolved.

- [ ] **Step 3: Write `NamespaceChecker`**

```kotlin
package dev.slne.mistra.server.descriptor

/**
 * Guards mistra's own identity. ADR-0004 keeps the *concept* of Paper's
 * NamespaceChecker without its Bukkit-specific prefix list.
 */
object NamespaceChecker {

    private val RESERVED_NAMES = setOf("mistra", "minestom")
    private val NAME_PATTERN = Regex("^[A-Za-z0-9_.-]+$")
    private val RESERVED_NAMESPACES = listOf("dev.slne.mistra.", "net.minestom.")

    fun validatePluginName(name: String) {
        if (name.lowercase() in RESERVED_NAMES) {
            throw InvalidDescriptorException("plugin name '$name' is reserved")
        }
        if (!NAME_PATTERN.matches(name)) {
            throw InvalidDescriptorException(
                "plugin name '$name' must match ${NAME_PATTERN.pattern} (no spaces)"
            )
        }
    }

    fun validateClassNamespace(className: String) {
        if (isReservedForLoading(className)) {
            throw InvalidDescriptorException("class '$className' is in a reserved namespace")
        }
    }

    /** True when a plugin jar must never be allowed to define this class. */
    fun isReservedForLoading(className: String): Boolean =
        RESERVED_NAMESPACES.any { className.startsWith(it) }
}
```

- [ ] **Step 4: Write the descriptor model and loader**

```kotlin
package dev.slne.mistra.server.descriptor

import dev.slne.mistra.api.plugin.DependencyInfo
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import dev.slne.mistra.api.plugin.PluginMeta
import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Required
import org.spongepowered.configurate.objectmapping.meta.Setting
import org.spongepowered.configurate.yaml.YamlConfigurationLoader

class InvalidDescriptorException(message: String) : Exception(message)

@ConfigSerializable
data class DependencyEntry(
    @Setting("load") private val loadOrNull: LoadOrder? = null,
    @Setting("required") private val requiredOrNull: Boolean? = null,
    @Setting("join-classpath") private val joinClasspathOrNull: Boolean? = null,
) : DependencyInfo {
    override val load: LoadOrder get() = loadOrNull ?: LoadOrder.OMIT
    override val required: Boolean get() = requiredOrNull ?: true
    override val joinClasspath: Boolean get() = joinClasspathOrNull ?: true
}

@ConfigSerializable
data class PluginDescriptor(
    @Required @Setting("name") private val nameField: String = "",
    @Required @Setting("version") private val versionField: String = "",
    @Required @Setting("main") private val mainField: String = "",
    @Setting("bootstrapper") override val bootstrapperClass: String? = null,
    @Setting("loader") override val loaderClass: String? = null,
    @Setting("provides") override val provides: List<String> = emptyList(),
    @Setting("has-open-classloader") override val hasOpenClassloader: Boolean = false,
    @Setting("description") override val description: String? = null,
    @Setting("authors") override val authors: List<String> = emptyList(),
    @Setting("contributors") override val contributors: List<String> = emptyList(),
    @Setting("website") override val website: String? = null,
    @Setting("prefix") override val loggerPrefix: String? = null,
    @Setting("dependencies")
    private val dependencyBlock: Map<DependencyPhase, Map<String, DependencyEntry>> = emptyMap(),
) : PluginMeta {

    override val name: String get() = nameField
    override val version: String get() = versionField
    override val mainClass: String get() = mainField

    override fun dependencies(phase: DependencyPhase): Map<String, DependencyInfo> =
        dependencyBlock[phase] ?: emptyMap()

    /** ADR-0003. Called by [DescriptorLoader] immediately after deserialization. */
    fun validate() {
        if (nameField.isBlank()) throw InvalidDescriptorException("'name' is required")
        if (versionField.isBlank()) throw InvalidDescriptorException("'version' is required")
        if (mainField.isBlank()) throw InvalidDescriptorException("'main' is required")

        NamespaceChecker.validatePluginName(nameField)
        NamespaceChecker.validateClassNamespace(mainField)
        bootstrapperClass?.let(NamespaceChecker::validateClassNamespace)
        loaderClass?.let(NamespaceChecker::validateClassNamespace)

        provides.forEach(NamespaceChecker::validatePluginName)

        if (name in dependencies(DependencyPhase.BOOTSTRAP) ||
            name in dependencies(DependencyPhase.PLUGIN)
        ) {
            throw InvalidDescriptorException("plugin '$name' declares a dependency on itself")
        }
    }
}
```

```kotlin
package dev.slne.mistra.server.descriptor

import dev.slne.mistra.api.plugin.PluginMeta
import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.nio.file.Path
import java.util.jar.JarFile

object DescriptorLoader {

    const val DESCRIPTOR_NAME = "mistra-plugin.yml"

    fun load(jar: JarFile, source: Path): PluginMeta {
        val entry = jar.getJarEntry(DESCRIPTOR_NAME)
            ?: throw InvalidDescriptorException("$source contains no $DESCRIPTOR_NAME")

        val descriptor = try {
            jar.getInputStream(entry).bufferedReader().use { reader ->
                val loader = YamlConfigurationLoader.builder()
                    .defaultOptions { options ->
                        options.serializers { it.registerAnnotatedObjects(objectMapperFactory()) }
                    }
                    .source { reader }
                    .build()
                loader.load().get(PluginDescriptor::class.java)
            }
        } catch (e: InvalidDescriptorException) {
            throw e
        } catch (e: Exception) {
            throw InvalidDescriptorException("could not parse $DESCRIPTOR_NAME in $source: ${e.message}")
        } ?: throw InvalidDescriptorException("$DESCRIPTOR_NAME in $source is empty")

        descriptor.validate()
        return descriptor
    }
}
```

- [ ] **Step 5: Run the tests**

Run: `./gradlew :mistra-server:test --tests '*DescriptorLoaderTest*'`
Expected: PASS, all seven tests.

If Configurate reports a missing-field error before `validate()` runs, the `@Required` annotation is firing first — that is fine, but the "rejects a missing required field" test then sees a Configurate exception wrapped as `InvalidDescriptorException` by the `catch` block, which still satisfies the assertion.

- [ ] **Step 6: Commit**

```bash
git add mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/PluginMeta.kt \
        mistra-server/src/main/kotlin/dev/slne/mistra/server/descriptor \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/descriptor
git commit -m "feat: parse and validate mistra-plugin.yml descriptors"
```

---

### Task 3: Visibility graph

Answers "may plugin A see plugin B's classes?" by reachability. Feeds the classloader groups. [ADR-0007]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/graph/DependencyGraph.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/graph/DependencyGraphTest.kt`

**Interfaces:**
- Consumes: `PluginMeta`, `DependencyPhase`, `DependencyInfo` (Task 2).
- Produces:
  - `class DependencyGraph(phase: DependencyPhase)` with `fun add(meta: PluginMeta)`, `fun remove(name: String)`, `fun isTransitiveDependency(from: PluginMeta, to: PluginMeta): Boolean`, `fun missingRequired(meta: PluginMeta): List<String>`

- [ ] **Step 1: Write the failing test**

```kotlin
package dev.slne.mistra.server.graph

import dev.slne.mistra.api.plugin.DependencyInfo
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import dev.slne.mistra.api.plugin.PluginMeta
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Minimal PluginMeta for graph tests. */
data class TestMeta(
    override val name: String,
    private val deps: Map<String, DependencyInfo> = emptyMap(),
    override val provides: List<String> = emptyList(),
) : PluginMeta {
    override val version = "1.0.0"
    override val mainClass = "test.$name"
    override val bootstrapperClass: String? = null
    override val loaderClass: String? = null
    override val hasOpenClassloader = false
    override val description: String? = null
    override val authors = emptyList<String>()
    override val contributors = emptyList<String>()
    override val website: String? = null
    override val loggerPrefix: String? = null
    override fun dependencies(phase: DependencyPhase) = deps
}

data class TestDep(
    override val load: LoadOrder = LoadOrder.OMIT,
    override val required: Boolean = true,
    override val joinClasspath: Boolean = true,
) : DependencyInfo

class DependencyGraphTest {

    private fun graph(vararg metas: PluginMeta) =
        DependencyGraph(DependencyPhase.PLUGIN).apply { metas.forEach(::add) }

    @Test
    fun `direct dependency is visible`() {
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep()))
        val beta = TestMeta("Beta")
        val g = graph(alpha, beta)

        assertTrue(g.isTransitiveDependency(alpha, beta))
        assertFalse(g.isTransitiveDependency(beta, alpha), "visibility is directional")
    }

    @Test
    fun `transitive dependency is visible`() {
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep()))
        val beta = TestMeta("Beta", mapOf("Gamma" to TestDep()))
        val gamma = TestMeta("Gamma")
        val g = graph(alpha, beta, gamma)

        assertTrue(g.isTransitiveDependency(alpha, gamma), "reachability, not direct neighbours")
    }

    @Test
    fun `unrelated plugin is not visible`() {
        val alpha = TestMeta("Alpha")
        val beta = TestMeta("Beta")
        assertFalse(graph(alpha, beta).isTransitiveDependency(alpha, beta))
    }

    @Test
    fun `join-classpath false removes visibility`() {
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep(joinClasspath = false)))
        val beta = TestMeta("Beta")
        assertFalse(graph(alpha, beta).isTransitiveDependency(alpha, beta))
    }

    @Test
    fun `provides alias resolves to the real provider`() {
        val alpha = TestMeta("Alpha", mapOf("Legacy" to TestDep()))
        val beta = TestMeta("Beta", provides = listOf("Legacy"))
        assertTrue(graph(alpha, beta).isTransitiveDependency(alpha, beta))
    }

    @Test
    fun `a cycle does not hang reachability`() {
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep()))
        val beta = TestMeta("Beta", mapOf("Alpha" to TestDep()))
        val g = graph(alpha, beta)

        assertTrue(g.isTransitiveDependency(alpha, beta))
        assertTrue(g.isTransitiveDependency(beta, alpha))
    }

    @Test
    fun `reports missing required dependencies, all of them`() {
        val alpha = TestMeta(
            "Alpha",
            mapOf(
                "Missing1" to TestDep(required = true),
                "Missing2" to TestDep(required = true),
                "OptionalGone" to TestDep(required = false),
            ),
        )
        assertEquals(listOf("Missing1", "Missing2"), graph(alpha).missingRequired(alpha).sorted())
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*DependencyGraphTest*'`
Expected: FAIL — `DependencyGraph` unresolved.

- [ ] **Step 3: Implement**

```kotlin
package dev.slne.mistra.server.graph

import com.google.common.graph.GraphBuilder
import com.google.common.graph.Graphs
import com.google.common.graph.MutableGraph
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.PluginMeta

/**
 * Which plugins may see which other plugins' classes, for one lifecycle phase.
 * Queried by reachability so transitive dependencies are visible. ADR-0004, ADR-0007.
 *
 * Only dependencies with `join-classpath: true` produce an edge; the load-order
 * graph is built separately from the same declarations. See [LoadOrderGraph].
 */
@Suppress("UnstableApiUsage")
class DependencyGraph(private val phase: DependencyPhase) {

    private val graph: MutableGraph<String> = GraphBuilder.directed().allowsSelfLoops(true).build()

    /** alias -> real plugin name, from `provides` */
    private val aliases = mutableMapOf<String, String>()
    private val known = mutableSetOf<String>()

    fun add(meta: PluginMeta) {
        known += meta.name
        graph.addNode(meta.name)
        meta.provides.forEach { alias -> aliases.putIfAbsent(alias, meta.name) }

        meta.dependencies(phase).forEach { (target, info) ->
            if (info.joinClasspath) {
                graph.addNode(target)
                graph.putEdge(meta.name, target)
            }
        }
    }

    fun remove(name: String) {
        known -= name
        graph.removeNode(name)
        aliases.entries.removeIf { it.value == name }
    }

    /** True when [to] is reachable from [from], following `provides` aliases. */
    fun isTransitiveDependency(from: PluginMeta, to: PluginMeta): Boolean {
        if (!graph.nodes().contains(from.name)) return false
        val reachable = Graphs.reachableNodes(graph, from.name)
        if (from.name == to.name) return false
        if (to.name in reachable) return true
        return to.provides.any { alias -> alias in reachable }
    }

    /** Names of required dependencies that no known plugin provides. ADR-0007. */
    fun missingRequired(meta: PluginMeta): List<String> =
        meta.dependencies(phase)
            .filterValues { it.required }
            .keys
            .filterNot { it in known || it in aliases }
}
```

Note `aliases.putIfAbsent` — first-wins, which is only deterministic because discovery is filename-sorted (Task 10). ADR-0007.

- [ ] **Step 4: Run the tests**

Run: `./gradlew :mistra-server:test --tests '*DependencyGraphTest*'`
Expected: PASS, all seven.

- [ ] **Step 5: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/graph/DependencyGraph.kt \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/graph/DependencyGraphTest.kt
git commit -m "feat: visibility dependency graph with reachability queries"
```

---

### Task 4: Load-order graph, topological sort, cycle breaking

Decides who runs first. A separate graph from Task 3 on purpose. [ADR-0007]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/graph/TopologicalSorter.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/graph/CycleBreaker.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/graph/LoadOrderGraph.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/graph/LoadOrderGraphTest.kt`

**Interfaces:**
- Consumes: `PluginMeta`, `DependencyPhase`, `LoadOrder` (Task 2); `TestMeta`/`TestDep` from Task 3's test file.
- Produces:
  - `object TopologicalSorter { fun <T : Comparable<T>> sort(graph: Graph<T>): List<T> }` — throws `GraphCycleException`
  - `class GraphCycleException(val remaining: Set<String>) : Exception`
  - `class CyclicLoadOrderException(val cycles: List<List<String>>) : Exception`
  - `class LoadOrderGraph(phase: DependencyPhase)` with `fun add(meta: PluginMeta)`, `fun order(): List<String>`, `val removedEdges: List<Pair<String, String>>`

- [ ] **Step 1: Write the failing test**

```kotlin
package dev.slne.mistra.server.graph

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import dev.slne.mistra.api.plugin.PluginMeta
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LoadOrderGraphTest {

    private fun order(vararg metas: PluginMeta): List<String> =
        LoadOrderGraph(DependencyPhase.PLUGIN).apply { metas.forEach(::add) }.order()

    @Test
    fun `load after puts the dependency first`() {
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep(load = LoadOrder.AFTER)))
        val result = order(alpha, TestMeta("Beta"))
        assertTrue(result.indexOf("Beta") < result.indexOf("Alpha"))
    }

    @Test
    fun `load before puts the dependency last`() {
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep(load = LoadOrder.BEFORE)))
        val result = order(alpha, TestMeta("Beta"))
        assertTrue(result.indexOf("Alpha") < result.indexOf("Beta"))
    }

    @Test
    fun `a hard required dependency implies an ordering edge even without load`() {
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep(load = LoadOrder.OMIT, required = true)))
        val result = order(alpha, TestMeta("Beta"))
        assertTrue(result.indexOf("Beta") < result.indexOf("Alpha"))
    }

    @Test
    fun `independent plugins are ordered deterministically by name`() {
        assertEquals(
            order(TestMeta("Charlie"), TestMeta("Alpha"), TestMeta("Bravo")),
            order(TestMeta("Bravo"), TestMeta("Charlie"), TestMeta("Alpha")),
        )
    }

    @Test
    fun `an unresolvable load-before target is ignored`() {
        val alpha = TestMeta("Alpha", mapOf("Ghost" to TestDep(load = LoadOrder.BEFORE, required = false)))
        assertEquals(listOf("Alpha"), order(alpha))
    }

    @Test
    fun `a simple cycle is broken by dropping the load-hint edge, not the required edge`() {
        // Alpha requires Beta (hard edge Beta->Alpha).
        // Beta declares an optional `load: after Alpha` hint (edge Alpha->Beta). Cycle.
        val alpha = TestMeta("Alpha", mapOf("Beta" to TestDep(load = LoadOrder.OMIT, required = true)))
        val beta = TestMeta("Beta", mapOf("Alpha" to TestDep(load = LoadOrder.AFTER, required = false)))

        val graph = LoadOrderGraph(DependencyPhase.PLUGIN).apply { add(alpha); add(beta) }
        val result = graph.order()

        assertTrue(result.indexOf("Beta") < result.indexOf("Alpha"), "the required edge survived")
        assertEquals(listOf("Alpha" to "Beta"), graph.removedEdges)
    }

    @Test
    fun `an unbreakable cycle is fatal`() {
        // Three mutually required plugins: every edge is a hard edge, and removing
        // one edge per cycle still leaves the graph cyclic in the retry.
        val a = TestMeta("A", mapOf("B" to TestDep(required = true), "C" to TestDep(required = true)))
        val b = TestMeta("B", mapOf("A" to TestDep(required = true), "C" to TestDep(required = true)))
        val c = TestMeta("C", mapOf("A" to TestDep(required = true), "B" to TestDep(required = true)))

        val ex = assertThrows<CyclicLoadOrderException> {
            LoadOrderGraph(DependencyPhase.PLUGIN).apply { add(a); add(b); add(c) }.order()
        }
        assertTrue(ex.cycles.isNotEmpty())
    }
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*LoadOrderGraphTest*'`
Expected: FAIL — `LoadOrderGraph` unresolved.

- [ ] **Step 3: Implement the sorter**

```kotlin
package dev.slne.mistra.server.graph

import com.google.common.graph.Graph

class GraphCycleException(val remaining: Set<String>) :
    Exception("cyclic graph, unresolved nodes: ${remaining.sorted()}")

/**
 * Kahn's algorithm. Ties are broken by natural order so the result is stable
 * regardless of insertion order — ADR-0006 values determinism over parallelism,
 * and that is worthless if the order itself wobbles.
 */
@Suppress("UnstableApiUsage")
object TopologicalSorter {

    fun sort(graph: Graph<String>): List<String> {
        val inDegree = graph.nodes().associateWith { graph.predecessors(it).size }.toMutableMap()
        val ready = java.util.PriorityQueue<String>()
        inDegree.filterValues { it == 0 }.keys.forEach(ready::add)

        val sorted = ArrayList<String>(graph.nodes().size)
        while (ready.isNotEmpty()) {
            val node = ready.poll()
            sorted += node
            for (successor in graph.successors(node).sorted()) {
                val next = inDegree.getValue(successor) - 1
                inDegree[successor] = next
                if (next == 0) ready += successor
            }
        }

        if (sorted.size != graph.nodes().size) {
            throw GraphCycleException(graph.nodes() - sorted.toSet())
        }
        return sorted
    }
}
```

- [ ] **Step 4: Implement the cycle breaker**

```kotlin
package dev.slne.mistra.server.graph

import com.google.common.graph.MutableGraph

/**
 * Finds simple cycles and removes ONE edge per cycle, deterministically.
 * ADR-0007: prefer discarding an edge contributed only by a `load:` hint over
 * one implied by a hard-required dependency; among equals, drop the edge whose
 * (from, to) pair sorts last. Removing one edge per cycle rather than all of
 * them keeps the discarded constraint set minimal, which is why overlapping
 * cycles can survive the first pass and the caller must retry exactly once.
 */
@Suppress("UnstableApiUsage")
class CycleBreaker(
    private val graph: MutableGraph<String>,
    /** Edges that came only from a `load:` hint — preferred removal candidates. */
    private val softEdges: Set<Pair<String, String>>,
) {

    val removed = mutableListOf<Pair<String, String>>()

    /** All simple cycles, as node lists. Johnson-style DFS over the current graph. */
    fun findCycles(): List<List<String>> {
        val cycles = mutableListOf<List<String>>()
        val seen = mutableSetOf<List<String>>()
        val path = ArrayList<String>()
        val onPath = mutableSetOf<String>()

        fun dfs(node: String) {
            path += node
            onPath += node
            for (next in graph.successors(node).sorted()) {
                if (next in onPath) {
                    val cycle = path.subList(path.indexOf(next), path.size).toList()
                    val canonical = canonicalise(cycle)
                    if (seen.add(canonical)) cycles += canonical
                } else if (path.size < graph.nodes().size + 1) {
                    dfs(next)
                }
            }
            path.removeLast()
            onPath -= node
        }

        graph.nodes().sorted().forEach { if (it !in onPath) dfs(it) }
        return cycles
    }

    /** Rotate a cycle so it starts at its smallest node — makes duplicates comparable. */
    private fun canonicalise(cycle: List<String>): List<String> {
        val pivot = cycle.indexOf(cycle.min())
        return cycle.subList(pivot, cycle.size) + cycle.subList(0, pivot)
    }

    /** Removes one edge from each cycle. Returns the cycles it acted on. */
    fun breakCycles(): List<List<String>> {
        val cycles = findCycles()
        for (cycle in cycles) {
            val edges = cycle.indices.map { i -> cycle[i] to cycle[(i + 1) % cycle.size] }
                .filter { graph.hasEdgeConnecting(it.first, it.second) }
            if (edges.isEmpty()) continue

            val victim = edges
                .sortedWith(
                    compareByDescending<Pair<String, String>> { it in softEdges }
                        .thenByDescending { it.first }
                        .thenByDescending { it.second },
                )
                .first()

            graph.removeEdge(victim.first, victim.second)
            removed += victim
        }
        return cycles
    }
}
```

- [ ] **Step 5: Implement the load-order graph**

```kotlin
package dev.slne.mistra.server.graph

import com.google.common.graph.GraphBuilder
import com.google.common.graph.MutableGraph
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import dev.slne.mistra.api.plugin.PluginMeta
import org.slf4j.LoggerFactory

class CyclicLoadOrderException(val cycles: List<List<String>>) :
    Exception("cyclic plugin load order: " + cycles.joinToString("; ") { it.joinToString(" -> ") })

/**
 * Who runs first, for one lifecycle phase. Built separately from [DependencyGraph]
 * because "load before me" and "I need your classes" are different questions.
 * ADR-0007.
 *
 * An edge `x -> y` means x runs before y.
 */
@Suppress("UnstableApiUsage")
class LoadOrderGraph(private val phase: DependencyPhase) {

    private val logger = LoggerFactory.getLogger(LoadOrderGraph::class.java)
    private val graph: MutableGraph<String> = GraphBuilder.directed().build()
    private val pending = mutableListOf<PluginMeta>()
    private val softEdges = mutableSetOf<Pair<String, String>>()

    val removedEdges: List<Pair<String, String>> get() = breaker?.removed.orEmpty()
    private var breaker: CycleBreaker? = null

    fun add(meta: PluginMeta) {
        graph.addNode(meta.name)
        pending += meta
    }

    fun order(): List<String> {
        buildEdges()

        return try {
            TopologicalSorter.sort(graph)
        } catch (_: GraphCycleException) {
            val cycleBreaker = CycleBreaker(graph, softEdges).also { breaker = it }
            val cycles = cycleBreaker.breakCycles()
            cycleBreaker.removed.forEach { (from, to) ->
                logger.warn("Dropped load-order constraint {} -> {} to break a dependency cycle", from, to)
            }
            try {
                TopologicalSorter.sort(graph)
            } catch (_: GraphCycleException) {
                throw CyclicLoadOrderException(cycles)
            }
        }
    }

    private fun buildEdges() {
        val known = pending.associateBy { it.name }
        val byAlias = buildMap {
            pending.forEach { meta -> meta.provides.forEach { putIfAbsent(it, meta.name) } }
        }

        fun resolve(target: String): String? = when {
            target in known -> target
            else -> byAlias[target]
        }

        for (meta in pending) {
            // `provides` alias -> real provider, so anything needing the alias runs after it.
            meta.provides.forEach { alias -> if (alias in known) graph.putEdge(meta.name, alias) }

            for ((target, info) in meta.dependencies(phase)) {
                val resolved = resolve(target) ?: continue // unresolvable target: ADR-0007, ignore
                if (resolved == meta.name) continue

                val fromHintOnly = info.load != LoadOrder.OMIT && !info.required

                when {
                    info.load == LoadOrder.BEFORE -> {
                        graph.putEdge(meta.name, resolved)
                        if (fromHintOnly) softEdges += meta.name to resolved
                    }
                    info.load == LoadOrder.AFTER -> {
                        graph.putEdge(resolved, meta.name)
                        if (fromHintOnly) softEdges += resolved to meta.name
                    }
                    info.required -> graph.putEdge(resolved, meta.name)
                }
            }
        }
    }
}
```

- [ ] **Step 6: Run the tests**

Run: `./gradlew :mistra-server:test --tests '*LoadOrderGraphTest*'`
Expected: PASS, all seven.

- [ ] **Step 7: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/graph \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/graph
git commit -m "feat: load-order graph with deterministic cycle breaking"
```

---

### Task 5: Test-fixture plugin jars

Classloader isolation cannot be honestly tested against mocks — it needs real jars loaded by real loaders. This task builds three tiny ones.

**Files:**
- Modify: `test-plugins/build.gradle.kts`
- Create: `test-plugins/src/alpha/java/fixture/alpha/AlphaApi.java`
- Create: `test-plugins/src/alpha/resources/mistra-plugin.yml`
- Create: `test-plugins/src/beta/java/fixture/beta/BetaMain.java`
- Create: `test-plugins/src/beta/resources/mistra-plugin.yml`
- Create: `test-plugins/src/gamma/java/fixture/gamma/GammaMain.java`
- Create: `test-plugins/src/gamma/resources/mistra-plugin.yml`
- Modify: `mistra-server/build.gradle.kts`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/FixturesTest.kt`

**Interfaces:**
- Consumes: Task 1's build.
- Produces: system property `mistra.test.plugins` pointing at a directory holding `alpha.jar`, `beta.jar`, `gamma.jar`; Kotlin helper `object Fixtures { val dir: Path; fun jar(name: String): Path }`.

Java, not Kotlin, for the fixtures: it keeps them free of a Kotlin-stdlib dependency so a fixture jar tests only what we mean it to.

- [ ] **Step 1: Write the fixture sources**

```java
// test-plugins/src/alpha/java/fixture/alpha/AlphaApi.java
package fixture.alpha;

public final class AlphaApi {
    public static String greet() { return "alpha"; }
}
```

```yaml
# test-plugins/src/alpha/resources/mistra-plugin.yml
name: Alpha
version: 1.0.0
main: fixture.alpha.AlphaApi
```

```java
// test-plugins/src/beta/java/fixture/beta/BetaMain.java
package fixture.beta;

public final class BetaMain {
    /** Beta DECLARES a dependency on Alpha, so this must resolve. */
    public static String callAlpha() { return fixture.alpha.AlphaApi.greet(); }
}
```

```yaml
# test-plugins/src/beta/resources/mistra-plugin.yml
name: Beta
version: 1.0.0
main: fixture.beta.BetaMain
dependencies:
  plugin:
    Alpha: { required: true, join-classpath: true }
```

```java
// test-plugins/src/gamma/java/fixture/gamma/GammaMain.java
package fixture.gamma;

public final class GammaMain {
    /** Gamma declares NO dependency on Alpha, so this must fail. */
    public static Class<?> loadAlpha() throws ClassNotFoundException {
        return Class.forName("fixture.alpha.AlphaApi", true, GammaMain.class.getClassLoader());
    }
}
```

```yaml
# test-plugins/src/gamma/resources/mistra-plugin.yml
name: Gamma
version: 1.0.0
main: fixture.gamma.GammaMain
```

- [ ] **Step 2: Write `test-plugins/build.gradle.kts`**

```kotlin
plugins { `java-library` }

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

val fixtures = listOf("alpha", "beta", "gamma")

sourceSets {
    fixtures.forEach { name -> create(name) }
}

// Beta compiles against Alpha's classes but must NOT bundle them — that is the
// whole point of the isolation test.
dependencies { "betaCompileOnly"(sourceSets["alpha"].output) }

val fixtureJars = fixtures.map { name ->
    tasks.register<Jar>("${name}Jar") {
        archiveFileName = "$name.jar"
        destinationDirectory = layout.buildDirectory.dir("test-plugins")
        from(sourceSets[name].output)
    }
}

val assembleFixtures by tasks.registering {
    dependsOn(fixtureJars)
    outputs.dir(layout.buildDirectory.dir("test-plugins"))
}

configurations.consumable("testPlugins") {
    outgoing.artifact(layout.buildDirectory.dir("test-plugins")) { builtBy(assembleFixtures) }
}
```

- [ ] **Step 3: Wire the fixtures into `mistra-server`'s tests**

Add to `mistra-server/build.gradle.kts`:

```kotlin
val testPlugins: Configuration by configurations.creating { isCanBeConsumed = false }

dependencies { testPlugins(project(path = ":test-plugins", configuration = "testPlugins")) }

tasks.test {
    val pluginDir = testPlugins
    inputs.files(pluginDir)
    doFirst { systemProperty("mistra.test.plugins", pluginDir.singleFile.absolutePath) }
}
```

- [ ] **Step 4: Write the fixture accessor and its test**

```kotlin
package dev.slne.mistra.server

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.test.assertTrue

object Fixtures {
    val dir: Path = Path.of(
        requireNotNull(System.getProperty("mistra.test.plugins")) {
            "system property mistra.test.plugins is not set — check mistra-server/build.gradle.kts"
        }
    )

    fun jar(name: String): Path = dir.resolve("$name.jar")
}

class FixturesTest {
    @Test
    fun `all three fixture jars are built`() {
        listOf("alpha", "beta", "gamma").forEach {
            assertTrue(Fixtures.jar(it).exists(), "missing fixture jar: $it")
        }
    }
}
```

- [ ] **Step 5: Run**

Run: `./gradlew :mistra-server:test --tests '*FixturesTest*'`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add test-plugins mistra-server/build.gradle.kts \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/FixturesTest.kt
git commit -m "test: build fixture plugin jars for classloader isolation tests"
```

---

### Task 6: Simple plugin classloader

Jar reading, package sealing, `CodeSource`. No group logic yet — this is the base class, and it is also what the throwaway loader for `loader:` classes uses (Task 9). [ADR-0004]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/SimplePluginClassLoader.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/classloader/SimplePluginClassLoaderTest.kt`

**Interfaces:**
- Consumes: `NamespaceChecker` (Task 2), `Fixtures` (Task 5).
- Produces: `open class SimplePluginClassLoader(name: String, source: Path, parent: ClassLoader) : URLClassLoader, Closeable` with `protected val jar: JarFile`, `override fun findClass(name: String): Class<*>`.

- [ ] **Step 1: Write the failing test**

```kotlin
package dev.slne.mistra.server.classloader

import dev.slne.mistra.server.Fixtures
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class SimplePluginClassLoaderTest {

    private fun loader(fixture: String) =
        SimplePluginClassLoader(fixture, Fixtures.jar(fixture), javaClass.classLoader)

    @Test
    fun `loads a class from its own jar`() {
        loader("alpha").use { cl ->
            val type = cl.loadClass("fixture.alpha.AlphaApi")
            assertSame(cl, type.classLoader, "must be defined by this loader, not the parent")
            assertEquals("alpha", type.getMethod("greet").invoke(null))
        }
    }

    @Test
    fun `delegates to the parent for platform classes`() {
        loader("alpha").use { cl ->
            assertSame(String::class.java, cl.loadClass("java.lang.String"))
        }
    }

    @Test
    fun `throws for a class that is not in the jar`() {
        loader("alpha").use { cl ->
            assertThrows<ClassNotFoundException> { cl.loadClass("fixture.beta.BetaMain") }
        }
    }

    @Test
    fun `refuses to define a class in a reserved namespace`() {
        loader("alpha").use { cl ->
            assertThrows<ClassNotFoundException> { cl.findClassForTest("dev.slne.mistra.api.Fake") }
        }
    }

    @Test
    fun `defines the package so sealing information is available`() {
        loader("alpha").use { cl ->
            cl.loadClass("fixture.alpha.AlphaApi")
            assertNotNull(cl.definedPackageForTest("fixture.alpha"))
        }
    }

    @Test
    fun `exposes resources from its own jar`() {
        loader("alpha").use { cl ->
            assertNotNull(cl.getResource("mistra-plugin.yml"))
        }
    }
}
```

`findClassForTest` and `definedPackageForTest` are thin `@VisibleForTesting` accessors, because `findClass` and `getDefinedPackage` are `protected`. Add them to the implementation in Step 3.

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*SimplePluginClassLoaderTest*'`
Expected: FAIL — unresolved reference.

- [ ] **Step 3: Implement**

```kotlin
package dev.slne.mistra.server.classloader

import dev.slne.mistra.server.descriptor.NamespaceChecker
import org.jetbrains.annotations.VisibleForTesting
import java.io.Closeable
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path
import java.security.CodeSource
import java.util.jar.JarFile

/**
 * A URLClassLoader over exactly one plugin jar. Reimplements the parts of
 * URLClassLoader.findClass we need control over: reserved-namespace rejection,
 * package definition from the manifest (so sealing works), and a CodeSource
 * carrying the jar's code signers so signed jars stay verifiable. ADR-0004.
 *
 * The JarFile is opened once and held for the loader's lifetime — plugins are
 * never unloaded (ADR-0011), so there is nothing to reopen for.
 */
open class SimplePluginClassLoader(
    name: String,
    protected val source: Path,
    parent: ClassLoader,
) : URLClassLoader(name, arrayOf(source.toUri().toURL()), parent), Closeable {

    protected val jar: JarFile = JarFile(source.toFile(), true, JarFile.OPEN_READ, JarFile.runtimeVersion())
    private val jarUrl: URL = source.toUri().toURL()
    private val manifest = jar.manifest

    override fun findClass(name: String): Class<*> {
        if (NamespaceChecker.isReservedForLoading(name)) {
            throw ClassNotFoundException("$name is in a namespace reserved by mistra")
        }

        val entry = jar.getJarEntry(name.replace('.', '/') + ".class")
            ?: throw ClassNotFoundException(name)

        val bytes = jar.getInputStream(entry).use { it.readAllBytes() }

        definePackageFor(name)

        val codeSource = CodeSource(jarUrl, entry.codeSigners)
        return defineClass(name, bytes, 0, bytes.size, codeSource)
    }

    private fun definePackageFor(className: String) {
        val packageName = className.substringBeforeLast('.', missingDelimiterValue = "")
        if (packageName.isEmpty() || getDefinedPackage(packageName) != null) return

        try {
            if (manifest != null) definePackage(packageName, manifest, jarUrl)
            else definePackage(packageName, null, null, null, null, null, null, null)
        } catch (_: IllegalArgumentException) {
            // Another thread defined it between our check and our call. Parallel-capable
            // loaders must tolerate this rather than fail the class load.
        }
    }

    override fun close() {
        try { super.close() } finally { jar.close() }
    }

    @VisibleForTesting
    fun findClassForTest(name: String): Class<*> = findClass(name)

    @VisibleForTesting
    fun definedPackageForTest(name: String): Package? = getDefinedPackage(name)

    companion object {
        init { registerAsParallelCapable() }
    }
}
```

- [ ] **Step 4: Run**

Run: `./gradlew :mistra-server:test --tests '*SimplePluginClassLoaderTest*'`
Expected: PASS, all six.

- [ ] **Step 5: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/SimplePluginClassLoader.kt \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/classloader/SimplePluginClassLoaderTest.kt
git commit -m "feat: per-plugin jar classloader with sealing and code signers"
```

---

### Task 7: Classloader groups and storage

The "combinable" half. A group is the set of peer loaders one plugin may delegate to. [ADR-0004]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/ConfiguredPluginClassLoader.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/group/PluginClassLoaderGroup.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/group/SimpleListClassLoaderGroup.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/group/StaticClassLoaderGroup.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/group/GlobalClassLoaderGroup.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/group/LockingClassLoaderGroup.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/MistraClassLoaderStorage.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/classloader/ClassLoaderGroupTest.kt`

**Interfaces:**
- Consumes: `PluginMeta` (Task 2), `DependencyGraph` (Task 3).
- Produces:
  - `interface ConfiguredPluginClassLoader { val meta: PluginMeta; var group: PluginClassLoaderGroup?; fun loadClass(name: String, resolve: Boolean, checkGroup: Boolean, checkLibraries: Boolean): Class<*> }`
  - `fun interface ClassLoaderAccess { fun canAccess(loader: ConfiguredPluginClassLoader): Boolean }`
  - `interface PluginClassLoaderGroup { val access: ClassLoaderAccess; fun getClassByName(name: String, resolve: Boolean, requester: ConfiguredPluginClassLoader): Class<*>?; fun add(loader: ConfiguredPluginClassLoader); fun remove(loader: ConfiguredPluginClassLoader) }`
  - `class MistraClassLoaderStorage` with `fun registerOpenGroup(loader): PluginClassLoaderGroup`, `fun registerAccessBackedGroup(loader, access): PluginClassLoaderGroup`, `fun unregister(loader)`

- [ ] **Step 1: Write the contracts**

```kotlin
package dev.slne.mistra.server.classloader

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup

/**
 * The four-argument loadClass contract. ADR-0004.
 *
 * `checkGroup = false` is how cycle safety works: when a group delegates into a
 * peer it passes false, capping group recursion at one hop. Never pass true from
 * inside group delegation.
 */
interface ConfiguredPluginClassLoader {
    val meta: PluginMeta
    var group: PluginClassLoaderGroup?

    fun loadClass(name: String, resolve: Boolean, checkGroup: Boolean, checkLibraries: Boolean): Class<*>
}
```

```kotlin
package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader

fun interface ClassLoaderAccess {
    fun canAccess(loader: ConfiguredPluginClassLoader): Boolean

    companion object {
        val NONE = ClassLoaderAccess { false }
        val ALL = ClassLoaderAccess { true }
    }
}

interface PluginClassLoaderGroup {
    val access: ClassLoaderAccess
    fun getClassByName(name: String, resolve: Boolean, requester: ConfiguredPluginClassLoader): Class<*>?
    fun add(loader: ConfiguredPluginClassLoader)
    fun remove(loader: ConfiguredPluginClassLoader)
}
```

- [ ] **Step 2: Write the failing test**

```kotlin
package dev.slne.mistra.server.classloader

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.group.ClassLoaderAccess
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup
import dev.slne.mistra.server.classloader.group.SimpleListClassLoaderGroup
import dev.slne.mistra.server.graph.TestMeta
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** A loader that "contains" a fixed set of class names. */
private class FakeLoader(
    override val meta: PluginMeta,
    private val owned: Map<String, Class<*>>,
) : ConfiguredPluginClassLoader {
    override var group: PluginClassLoaderGroup? = null
    var lastCheckGroup: Boolean? = null

    override fun loadClass(name: String, resolve: Boolean, checkGroup: Boolean, checkLibraries: Boolean): Class<*> {
        lastCheckGroup = checkGroup
        if (checkGroup) {
            group?.getClassByName(name, resolve, this)?.let { return it }
        }
        return owned[name] ?: throw ClassNotFoundException(name)
    }
}

class ClassLoaderGroupTest {

    @Test
    fun `finds a class held by a peer`() {
        val alpha = FakeLoader(TestMeta("Alpha"), mapOf("x.A" to String::class.java))
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val group = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)

        assertSame(String::class.java, group.getClassByName("x.A", false, beta))
    }

    @Test
    fun `returns null when no peer has the class`() {
        val alpha = FakeLoader(TestMeta("Alpha"), emptyMap())
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val group = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)

        assertNull(group.getClassByName("x.Missing", false, beta))
    }

    @Test
    fun `delegation into a peer always passes checkGroup false`() {
        val alpha = FakeLoader(TestMeta("Alpha"), emptyMap())
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val group = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)

        group.getClassByName("x.Missing", false, beta)

        assertEquals(false, alpha.lastCheckGroup, "one-hop cap: this is what makes cycles safe")
    }

    @Test
    fun `mutually grouped loaders do not recurse forever`() {
        val alpha = FakeLoader(TestMeta("Alpha"), emptyMap())
        val beta = FakeLoader(TestMeta("Beta"), emptyMap())
        val groupA = SimpleListClassLoaderGroup(mutableListOf(beta), ClassLoaderAccess.ALL)
        val groupB = SimpleListClassLoaderGroup(mutableListOf(alpha), ClassLoaderAccess.ALL)
        alpha.group = groupA
        beta.group = groupB

        // Would StackOverflowError if checkGroup were propagated as true.
        assertNull(alpha.loadClassOrNull("x.Missing"))
    }

    private fun ConfiguredPluginClassLoader.loadClassOrNull(name: String): Class<*>? =
        try { loadClass(name, false, true, true) } catch (_: ClassNotFoundException) { null }
}
```

- [ ] **Step 3: Run to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*ClassLoaderGroupTest*'`
Expected: FAIL — `SimpleListClassLoaderGroup` unresolved.

- [ ] **Step 4: Implement the groups**

```kotlin
package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader

/**
 * Shared delegation loop. ADR-0004: every peer lookup passes checkGroup = false,
 * which caps group recursion at one hop and is the entire cycle-safety mechanism.
 */
open class SimpleListClassLoaderGroup(
    protected val classloaders: MutableList<ConfiguredPluginClassLoader>,
    override val access: ClassLoaderAccess,
) : PluginClassLoaderGroup {

    override fun getClassByName(
        name: String,
        resolve: Boolean,
        requester: ConfiguredPluginClassLoader,
    ): Class<*>? {
        for (loader in classloaders) {
            if (loader === requester) continue
            try {
                return loader.loadClass(name, resolve, false, true)
            } catch (_: ClassNotFoundException) {
                // try the next peer
            }
        }
        return null
    }

    override fun add(loader: ConfiguredPluginClassLoader) {
        if (loader !in classloaders) classloaders += loader
    }

    override fun remove(loader: ConfiguredPluginClassLoader) {
        classloaders -= loader
    }
}
```

```kotlin
package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader

/**
 * One plugin's frozen peer list, filtered by an access predicate derived from the
 * resolved dependency graph. ADR-0004.
 */
class StaticClassLoaderGroup(
    loaders: MutableList<ConfiguredPluginClassLoader>,
    access: ClassLoaderAccess,
    private val owner: ConfiguredPluginClassLoader,
) : SimpleListClassLoaderGroup(loaders, access) {

    override fun add(loader: ConfiguredPluginClassLoader) {
        if (loader !== owner && access.canAccess(loader)) super.add(loader)
    }
}
```

```kotlin
package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader

/** Everyone. Backs `has-open-classloader: true`. ADR-0004. */
class GlobalClassLoaderGroup(
    loaders: MutableList<ConfiguredPluginClassLoader> = mutableListOf(),
) : SimpleListClassLoaderGroup(loaders, ClassLoaderAccess.ALL) {
    val loaders: List<ConfiguredPluginClassLoader> get() = classloaders.toList()
}
```

```kotlin
package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Thread-safety decorator: one lock per class name, so lookups do not serialise globally. */
class LockingClassLoaderGroup(private val delegate: PluginClassLoaderGroup) : PluginClassLoaderGroup {

    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    override val access: ClassLoaderAccess get() = delegate.access

    override fun getClassByName(
        name: String,
        resolve: Boolean,
        requester: ConfiguredPluginClassLoader,
    ): Class<*>? {
        val lock = locks.computeIfAbsent(name) { ReentrantLock() }
        return try {
            lock.withLock { delegate.getClassByName(name, resolve, requester) }
        } finally {
            locks.remove(name, lock)
        }
    }

    override fun add(loader: ConfiguredPluginClassLoader) = delegate.add(loader)
    override fun remove(loader: ConfiguredPluginClassLoader) = delegate.remove(loader)
}
```

- [ ] **Step 5: Implement the storage**

```kotlin
package dev.slne.mistra.server.classloader

import dev.slne.mistra.server.classloader.group.ClassLoaderAccess
import dev.slne.mistra.server.classloader.group.GlobalClassLoaderGroup
import dev.slne.mistra.server.classloader.group.LockingClassLoaderGroup
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup
import dev.slne.mistra.server.classloader.group.StaticClassLoaderGroup

/**
 * Owns every classloader group. An instance, not a global static, so tests can
 * build one per case. ADR-0004.
 */
class MistraClassLoaderStorage {

    private val globalGroup = GlobalClassLoaderGroup()
    private val groups = mutableListOf<PluginClassLoaderGroup>(globalGroup)

    /** `has-open-classloader: true`: the plugin's group IS the global group. */
    @Synchronized
    fun registerOpenGroup(loader: ConfiguredPluginClassLoader): PluginClassLoaderGroup {
        linkIntoExistingGroups(loader)
        globalGroup.add(loader)
        return globalGroup
    }

    /** The normal path: a frozen snapshot filtered by [access]. */
    @Synchronized
    fun registerAccessBackedGroup(
        loader: ConfiguredPluginClassLoader,
        access: ClassLoaderAccess,
    ): PluginClassLoaderGroup {
        val visible = globalGroup.loaders.filter { it !== loader && access.canAccess(it) }.toMutableList()
        val group = LockingClassLoaderGroup(StaticClassLoaderGroup(visible, access, loader))

        linkIntoExistingGroups(loader)
        globalGroup.add(loader)
        groups += group
        return group
    }

    @Synchronized
    fun unregister(loader: ConfiguredPluginClassLoader) {
        groups.forEach { it.remove(loader) }
        globalGroup.remove(loader)
    }

    /** Make this loader visible to every already-registered group that accepts it. */
    private fun linkIntoExistingGroups(loader: ConfiguredPluginClassLoader) {
        groups.forEach { group -> if (group.access.canAccess(loader)) group.add(loader) }
    }
}
```

- [ ] **Step 6: Run**

Run: `./gradlew :mistra-server:test --tests '*ClassLoaderGroupTest*'`
Expected: PASS, all four.

- [ ] **Step 7: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/classloader/ClassLoaderGroupTest.kt
git commit -m "feat: classloader groups with one-hop delegation and storage"
```

---

### Task 8: The plugin classloader

Puts Tasks 6 and 7 together and adds the sibling library loader. This is where isolation becomes real and testable end-to-end. [ADR-0004]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/MistraPluginClassLoader.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/classloader/IsolationTest.kt`

**Interfaces:**
- Consumes: `SimplePluginClassLoader` (Task 6), group types + storage (Task 7), `DependencyGraph` (Task 3), `Fixtures` (Task 5).
- Produces: `class MistraPluginClassLoader(meta, source, parent, libraryLoader: URLClassLoader?) : SimplePluginClassLoader, ConfiguredPluginClassLoader` with `fun refreshGroup(storage: MistraClassLoaderStorage, graph: DependencyGraph)`.

- [ ] **Step 1: Write the failing isolation test**

```kotlin
package dev.slne.mistra.server.classloader

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.Fixtures
import dev.slne.mistra.server.descriptor.DescriptorLoader
import dev.slne.mistra.server.graph.DependencyGraph
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.lang.reflect.InvocationTargetException
import java.util.jar.JarFile
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class IsolationTest {

    private val loaders = mutableListOf<MistraPluginClassLoader>()
    private val storage = MistraClassLoaderStorage()

    private fun load(fixture: String): MistraPluginClassLoader {
        val path = Fixtures.jar(fixture)
        val meta = JarFile(path.toFile()).use { DescriptorLoader.load(it, path) }
        return MistraPluginClassLoader(meta, path, javaClass.classLoader, null).also { loaders += it }
    }

    private fun wire(vararg cls: MistraPluginClassLoader) {
        val graph = DependencyGraph(DependencyPhase.PLUGIN)
        cls.forEach { graph.add(it.meta) }
        cls.forEach { it.refreshGroup(storage, graph) }
    }

    @AfterEach fun close() { loaders.forEach { it.close() } }

    @Test
    fun `a declared dependency's classes are visible`() {
        val alpha = load("alpha")
        val beta = load("beta")
        wire(alpha, beta)

        val betaMain = beta.loadClass("fixture.beta.BetaMain")
        assertEquals("alpha", betaMain.getMethod("callAlpha").invoke(null))
    }

    @Test
    fun `an undeclared dependency's classes are NOT visible`() {
        val alpha = load("alpha")
        val gamma = load("gamma")
        wire(alpha, gamma)

        val gammaMain = gamma.loadClass("fixture.gamma.GammaMain")
        val thrown = assertThrows<InvocationTargetException> { gammaMain.getMethod("loadAlpha").invoke(null) }
        assertSame(ClassNotFoundException::class.java, thrown.cause!!.javaClass)
    }

    @Test
    fun `has-open-classloader sees everything`() {
        val alpha = load("alpha")
        val gamma = load("gamma")

        val graph = DependencyGraph(DependencyPhase.PLUGIN)
        listOf(alpha, gamma).forEach { graph.add(it.meta) }
        alpha.refreshGroup(storage, graph)
        // Simulate `has-open-classloader: true` on gamma.
        gamma.group = storage.registerOpenGroup(gamma)

        val gammaMain = gamma.loadClass("fixture.gamma.GammaMain")
        assertNotNull(gammaMain.getMethod("loadAlpha").invoke(null))
    }

    @Test
    fun `resources are never shared across the group`() {
        val alpha = load("alpha")
        val beta = load("beta")
        wire(alpha, beta)

        // Both jars have their own mistra-plugin.yml; beta must see exactly one — its own.
        val urls = beta.getResources("mistra-plugin.yml").toList()
        assertEquals(1, urls.size, "group must not contribute resources")
    }

    @Test
    fun `a class the peer also lacks yields ClassNotFoundException, not a hang`() {
        val alpha = load("alpha")
        val beta = load("beta")
        wire(alpha, beta)

        assertThrows<ClassNotFoundException> { beta.loadClass("nowhere.Missing") }
    }

    @Test
    fun `parent classes win over anything in the jar`() {
        val alpha = load("alpha")
        wire(alpha)
        assertSame(String::class.java, alpha.loadClass("java.lang.String"))
    }

    @Test
    fun `group is null before refreshGroup and set after`() {
        val alpha = load("alpha")
        assertNull(alpha.group)
        wire(alpha)
        assertNotNull(alpha.group)
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*IsolationTest*'`
Expected: FAIL — `MistraPluginClassLoader` unresolved.

- [ ] **Step 3: Implement**

```kotlin
package dev.slne.mistra.server.classloader

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.group.ClassLoaderAccess
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup
import dev.slne.mistra.server.graph.DependencyGraph
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path
import java.util.Collections

/**
 * A plugin's classloader. ADR-0004.
 *
 * Lookup order: parent (app loader: Minestom, Kotlin, mistra-api) -> own jar ->
 * own libraries -> group. The library loader is a SIBLING, not a parent, so a
 * plugin's libraries never shadow the platform.
 */
class MistraPluginClassLoader(
    override val meta: PluginMeta,
    source: Path,
    parent: ClassLoader,
    private val libraryLoader: URLClassLoader?,
) : SimplePluginClassLoader(meta.name, source, parent), ConfiguredPluginClassLoader {

    override var group: PluginClassLoaderGroup? = null

    override fun loadClass(name: String, resolve: Boolean): Class<*> =
        loadClass(name, resolve, checkGroup = true, checkLibraries = true)

    override fun loadClass(
        name: String,
        resolve: Boolean,
        checkGroup: Boolean,
        checkLibraries: Boolean,
    ): Class<*> {
        // 1 + 2: parent, then own jar (standard URLClassLoader delegation).
        try {
            val found = super<SimplePluginClassLoader>.loadClass(name, resolve)
            // When we are being consulted as a peer (checkGroup == false) we may only
            // answer with classes we actually own; otherwise every peer would happily
            // re-answer with a parent class and defeat the search.
            if (checkGroup || found.classLoader === this) return found
        } catch (_: ClassNotFoundException) {
            // fall through
        }

        // 3: own libraries.
        if (checkLibraries && libraryLoader != null) {
            try {
                return libraryLoader.loadClass(name)
            } catch (_: ClassNotFoundException) {
                // fall through
            }
        }

        // 4: the group — one hop only.
        if (checkGroup) {
            val currentGroup = checkNotNull(group) {
                "classloader group for ${meta.name} is not initialised; call refreshGroup first"
            }
            currentGroup.getClassByName(name, resolve, this)?.let { return it }
        }

        throw ClassNotFoundException(name)
    }

    /** Own jar, then own libraries. Never the group. ADR-0004. */
    override fun getResource(name: String): URL? =
        findResource(name) ?: libraryLoader?.getResource(name)

    override fun getResources(name: String): Enumeration<URL> {
        val urls = ArrayList<URL>()
        findResources(name).asIterator().forEachRemaining(urls::add)
        libraryLoader?.getResources(name)?.asIterator()?.forEachRemaining(urls::add)
        return Collections.enumeration(urls)
    }

    /**
     * (Re)builds this plugin's group from a resolved dependency graph. Called once
     * per phase, because bootstrap and plugin dependencies can differ. ADR-0004.
     */
    fun refreshGroup(storage: MistraClassLoaderStorage, graph: DependencyGraph) {
        if (meta.hasOpenClassloader) {
            if (group == null) group = storage.registerOpenGroup(this)
            return
        }

        group?.let { storage.unregister(this) }

        val access = ClassLoaderAccess { candidate ->
            graph.isTransitiveDependency(meta, candidate.meta)
        }
        group = storage.registerAccessBackedGroup(this, access)
    }

    override fun close() {
        try { libraryLoader?.close() } finally { super.close() }
    }

    companion object {
        init { registerAsParallelCapable() }
    }
}
```

Add `import java.util.Enumeration` if the IDE does not add it.

- [ ] **Step 4: Run**

Run: `./gradlew :mistra-server:test --tests '*IsolationTest*'`
Expected: PASS, all seven. The second test (`an undeclared dependency's classes are NOT visible`) is the load-bearing one — if it passes, isolation works.

- [ ] **Step 5: Run the whole suite**

Run: `./gradlew test`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/classloader/MistraPluginClassLoader.kt \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/classloader/IsolationTest.kt
git commit -m "feat: isolated-but-combinable plugin classloader"
```

---

### Task 9: Library loader

The `loader:` hook and Maven resolution. Produces the sibling library loader Task 8 already accepts. [ADR-0005]

**Files:**
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/loader/ClassPathLibrary.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/loader/MistraClasspathBuilder.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/loader/MistraPluginLoader.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/loader/library/JarLibrary.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/loader/library/MavenLibraryResolver.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/library/ClasspathBuilderImpl.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/library/ClasspathBuilderTest.kt`

**Interfaces:**
- Consumes: `SimplePluginClassLoader` (Task 6) for the throwaway loader.
- Produces:
  - `interface LibraryStore { fun addLibrary(path: Path) }`
  - `fun interface ClassPathLibrary { fun register(store: LibraryStore) }`
  - `interface MistraClasspathBuilder { val meta: PluginMeta; val dataDirectory: Path; fun addLibrary(library: ClassPathLibrary): MistraClasspathBuilder }`
  - `fun interface MistraPluginLoader { fun classloader(builder: MistraClasspathBuilder) }`
  - `class JarLibrary(path: Path) : ClassPathLibrary`
  - `class MavenLibraryResolver : ClassPathLibrary` with `addRepository(RemoteRepository)`, `addDependency(Dependency)`
  - `class ClasspathBuilderImpl(meta, dataDirectory) : MistraClasspathBuilder` with `fun buildLibraryLoader(parent: ClassLoader): URLClassLoader?`
  - `object PluginLoaderRunner { fun run(meta: PluginMeta, source: Path, dataDirectory: Path, parent: ClassLoader): URLClassLoader? }`

- [ ] **Step 1: Write the API types**

```kotlin
package dev.slne.mistra.api.plugin.loader

import dev.slne.mistra.api.plugin.PluginMeta
import java.nio.file.Path

class LibraryLoadingException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Where a resolved artifact is handed to. */
interface LibraryStore {
    fun addLibrary(path: Path)
}

/**
 * A declaration of libraries. Resolution is deferred until [register] is called,
 * so declaring is cheap and IO happens once, at classpath-build time. ADR-0005.
 */
fun interface ClassPathLibrary {
    fun register(store: LibraryStore)
}

interface MistraClasspathBuilder {
    val meta: PluginMeta
    val dataDirectory: Path
    fun addLibrary(library: ClassPathLibrary): MistraClasspathBuilder
}

/**
 * Declared as `loader:` in mistra-plugin.yml. ADR-0005.
 *
 * IMPORTANT: your loader class is instantiated on a THROWAWAY classloader, not
 * your plugin's. Static state you set here does not reach your plugin.
 */
fun interface MistraPluginLoader {
    fun classloader(builder: MistraClasspathBuilder)
}
```

```kotlin
package dev.slne.mistra.api.plugin.loader.library

import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryLoadingException
import dev.slne.mistra.api.plugin.loader.LibraryStore
import java.nio.file.Files
import java.nio.file.Path

/** A single jar already on disk. */
class JarLibrary(private val path: Path) : ClassPathLibrary {
    override fun register(store: LibraryStore) {
        if (!Files.exists(path)) throw LibraryLoadingException("library jar does not exist: $path")
        store.addLibrary(path)
    }
}
```

```kotlin
package dev.slne.mistra.api.plugin.loader.library

import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryLoadingException
import dev.slne.mistra.api.plugin.loader.LibraryStore
import org.eclipse.aether.RepositorySystem
import org.eclipse.aether.artifact.Artifact
import org.eclipse.aether.collection.CollectRequest
import org.eclipse.aether.graph.Dependency
import org.eclipse.aether.repository.LocalRepository
import org.eclipse.aether.repository.RemoteRepository
import org.eclipse.aether.resolution.DependencyRequest
import org.eclipse.aether.resolution.DependencyResult
import org.eclipse.aether.supplier.RepositorySystemSupplier
import org.eclipse.aether.util.artifact.JavaScopes
import org.eclipse.aether.util.filter.DependencyFilterUtils
import java.nio.file.Path

/**
 * Transitive Maven resolution via Eclipse Aether. ADR-0005.
 *
 * Artifacts are cached in `libraries/` next to the server jar, shared across
 * plugins — the cache is shared, the resulting classloaders are not.
 */
class MavenLibraryResolver : ClassPathLibrary {

    private val repositories = mutableListOf<RemoteRepository>()
    private val dependencies = mutableListOf<Dependency>()

    fun addRepository(repository: RemoteRepository): MavenLibraryResolver =
        apply { repositories += repository }

    fun addDependency(dependency: Dependency): MavenLibraryResolver =
        apply { dependencies += dependency }

    override fun register(store: LibraryStore) {
        val system: RepositorySystem = RepositorySystemSupplier().get()
        val session = org.eclipse.aether.util.repository.SimpleArtifactDescriptorPolicy(true, true)
            .let {
                org.apache.maven.repository.internal.MavenRepositorySystemUtils.newSession().apply {
                    setLocalRepositoryManager(
                        system.newLocalRepositoryManager(this, LocalRepository(CACHE_DIR.toFile()))
                    )
                    setArtifactDescriptorPolicy(it)
                    setSystemProperties(System.getProperties())
                }
            }

        val request = DependencyRequest(
            CollectRequest(null as Dependency?, dependencies, repositories),
            DependencyFilterUtils.classpathFilter(JavaScopes.RUNTIME),
        )

        val result: DependencyResult = try {
            system.resolveDependencies(session, request)
        } catch (e: Exception) {
            throw LibraryLoadingException("could not resolve plugin libraries: ${e.message}", e)
        }

        result.artifactResults.forEach { artifactResult ->
            val artifact: Artifact = artifactResult.artifact
            store.addLibrary(artifact.file.toPath())
        }
    }

    companion object {
        val CACHE_DIR: Path = Path.of("libraries")
        const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2/"
    }
}
```

If `RepositorySystemSupplier` is not present in the resolver version the catalog pins, the replacement is `org.apache.maven.repository.internal.MavenRepositorySystemUtils.newServiceLocator()` — check `maven-resolver-supplier`'s javadoc for the version you resolved and adapt. The rest of the class is unaffected.

- [ ] **Step 2: Write the failing test**

```kotlin
package dev.slne.mistra.server.library

import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryLoadingException
import dev.slne.mistra.api.plugin.loader.library.JarLibrary
import dev.slne.mistra.server.Fixtures
import dev.slne.mistra.server.graph.TestMeta
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ClasspathBuilderTest {

    @Test
    fun `no libraries means no library loader`(@TempDir dir: Path) {
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        assertNull(builder.buildLibraryLoader(javaClass.classLoader))
    }

    @Test
    fun `a jar library becomes loadable`(@TempDir dir: Path) {
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        builder.addLibrary(JarLibrary(Fixtures.jar("alpha")))

        val loader = assertNotNull(builder.buildLibraryLoader(javaClass.classLoader))
        loader.use {
            assertEquals("alpha", it.loadClass("fixture.alpha.AlphaApi").getMethod("greet").invoke(null))
        }
    }

    @Test
    fun `registration is deferred until the loader is built`(@TempDir dir: Path) {
        var registered = false
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        builder.addLibrary(ClassPathLibrary { registered = true })

        assertEquals(false, registered, "declaring must not do IO")
        builder.buildLibraryLoader(javaClass.classLoader)
        assertEquals(true, registered)
    }

    @Test
    fun `a missing jar fails loudly`(@TempDir dir: Path) {
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        builder.addLibrary(JarLibrary(dir.resolve("nope.jar")))
        assertThrows<LibraryLoadingException> { builder.buildLibraryLoader(javaClass.classLoader) }
    }
}
```

- [ ] **Step 3: Run to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*ClasspathBuilderTest*'`
Expected: FAIL — `ClasspathBuilderImpl` unresolved.

- [ ] **Step 4: Implement the server side**

```kotlin
package dev.slne.mistra.server.library

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryStore
import dev.slne.mistra.api.plugin.loader.MistraClasspathBuilder
import dev.slne.mistra.api.plugin.loader.MistraPluginLoader
import dev.slne.mistra.server.classloader.SimplePluginClassLoader
import org.slf4j.LoggerFactory
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path

class ClasspathBuilderImpl(
    override val meta: PluginMeta,
    override val dataDirectory: Path,
) : MistraClasspathBuilder {

    private val libraries = mutableListOf<ClassPathLibrary>()

    override fun addLibrary(library: ClassPathLibrary): MistraClasspathBuilder =
        apply { libraries += library }

    /**
     * One flat URLClassLoader per plugin, parented on the app loader — a SIBLING
     * of the plugin loader, never its parent. ADR-0004, ADR-0005.
     * Returns null when the plugin declared no libraries.
     */
    fun buildLibraryLoader(parent: ClassLoader): URLClassLoader? {
        if (libraries.isEmpty()) return null

        val paths = mutableListOf<Path>()
        val store = LibraryStore { paths += it }
        libraries.forEach { it.register(store) }
        if (paths.isEmpty()) return null

        val urls: Array<URL> = paths.map { it.toUri().toURL() }.toTypedArray()
        return URLClassLoader("${meta.name}-libraries", urls, parent)
    }
}

/**
 * Runs a plugin's `loader:` class on a THROWAWAY classloader so its static state
 * cannot leak into the plugin's runtime. ADR-0005.
 */
object PluginLoaderRunner {

    private val logger = LoggerFactory.getLogger(PluginLoaderRunner::class.java)

    fun run(meta: PluginMeta, source: Path, dataDirectory: Path, parent: ClassLoader): URLClassLoader? {
        val loaderClass = meta.loaderClass ?: return null

        val builder = ClasspathBuilderImpl(meta, dataDirectory)
        SimplePluginClassLoader("${meta.name}-loader", source, parent).use { throwaway ->
            val instance = throwaway.loadClass(loaderClass)
                .getDeclaredConstructor()
                .apply { isAccessible = true }
                .newInstance() as MistraPluginLoader
            instance.classloader(builder)
        }

        logger.debug("Resolved libraries for {}", meta.name)
        return builder.buildLibraryLoader(parent)
    }
}
```

- [ ] **Step 5: Run**

Run: `./gradlew :mistra-server:test --tests '*ClasspathBuilderTest*'`
Expected: PASS, all four.

- [ ] **Step 6: Commit**

```bash
git add mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/loader \
        mistra-server/src/main/kotlin/dev/slne/mistra/server/library \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/library
git commit -m "feat: per-plugin maven library loader with throwaway loader classloader"
```

---

### Task 10: Coroutine dispatchers

The tick bridge. Lifted from surf, which gets this right, with cancellation of the underlying Minestom `Task`. [ADR-0009]

**Files:**
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/coroutine/MistraDispatchers.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/api/coroutine/TickDurationTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces: `object MistraDispatchers { val Tick: CoroutineDispatcher; val TickEnd: CoroutineDispatcher; val IO: CoroutineDispatcher }`, `val Int.ticks: Duration`.

- [ ] **Step 1: Implement**

```kotlin
package dev.slne.mistra.api.coroutine

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import net.minestom.server.MinecraftServer
import net.minestom.server.timer.ExecutionType
import net.minestom.server.timer.Task
import net.minestom.server.timer.TaskSchedule
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** A tick is 50 ms; the -25 ms centres the deadline mid-tick. */
val Int.ticks: Duration get() = (this * 50L - 25).milliseconds

/**
 * Dispatchers for plugin coroutines. ADR-0009.
 *
 * [Tick] is the default for a plugin's scope: world mutation from `launch { }`
 * is the common case and it should be the safe one. Blocking work belongs on
 * [IO].
 *
 * These always dispatch — they do not short-circuit when already on a tick
 * thread. Minestom exposes no supported way to ask "am I on a tick thread"
 * (TickThread is public but @ApiStatus.Internal), and unconditional dispatch is
 * predictable.
 */
object MistraDispatchers {

    val Tick: CoroutineDispatcher = TickDispatcher(ExecutionType.TICK_START)
    val TickEnd: CoroutineDispatcher = TickDispatcher(ExecutionType.TICK_END)

    val IO: CoroutineDispatcher = Executors.newThreadPerTaskExecutor(
        ThreadFactory { runnable -> Thread.ofVirtual().name("mistra-io-", 0).unstarted(runnable) }
    ).asCoroutineDispatcher()

    @OptIn(InternalCoroutinesApi::class)
    private class TickDispatcher(private val executionType: ExecutionType) : CoroutineDispatcher(), Delay {

        private val scheduler get() = MinecraftServer.getSchedulerManager()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            scheduler.scheduleNextTick(block, executionType)
        }

        override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
            val task = schedule(timeMillis) { with(continuation) { resumeUndispatched(Unit) } }
            continuation.invokeOnCancellation { task.cancel() }
        }

        override fun invokeOnTimeout(
            timeMillis: Long,
            block: Runnable,
            context: CoroutineContext,
        ): DisposableHandle {
            val task = schedule(timeMillis, block)
            return DisposableHandle { task.cancel() }
        }

        private fun schedule(timeMillis: Long, block: Runnable): Task = scheduler.scheduleTask(
            block,
            if (timeMillis <= 0L) TaskSchedule.immediate() else TaskSchedule.millis(timeMillis),
            TaskSchedule.stop(),
            executionType,
        )

        override fun toString() = "MistraDispatchers.${if (executionType == ExecutionType.TICK_START) "Tick" else "TickEnd"}"
    }
}
```

- [ ] **Step 2: Write a test for the part that does not need a running server**

Dispatching genuinely requires a live `MinecraftServer`; that is covered by the end-to-end test in Task 17. Here, test the tick arithmetic and that `IO` actually runs on virtual threads.

```kotlin
package dev.slne.mistra.api.coroutine

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class TickDurationTest {

    @Test
    fun `one tick is just under 50ms`() = assertEquals(25.milliseconds, 1.ticks)

    @Test
    fun `twenty ticks is just under a second`() = assertEquals(975.milliseconds, 20.ticks)

    @Test
    fun `IO dispatches onto a virtual thread`() = runBlocking {
        val isVirtual = withContext(MistraDispatchers.IO) { Thread.currentThread().isVirtual }
        assertTrue(isVirtual)
    }
}
```

- [ ] **Step 3: Run**

Run: `./gradlew :mistra-server:test --tests '*TickDurationTest*'`
Expected: PASS.

- [ ] **Step 4: Commit**

```bash
git add mistra-api/src/main/kotlin/dev/slne/mistra/api/coroutine \
        mistra-server/src/test/kotlin/dev/slne/mistra/api/coroutine
git commit -m "feat: tick and virtual-thread coroutine dispatchers"
```

---

### Task 11: Plugin API surface

`MistraPlugin`, `MistraBootstrap`, the contexts and the event registry. [ADR-0006, ADR-0009, ADR-0010, ADR-0013]

**Files:**
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/event/EventRegistrar.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/event/PluginEventRegistry.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/ServerConfigView.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/PluginContext.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/BootstrapContext.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/MistraBootstrap.kt`
- Create: `mistra-api/src/main/kotlin/dev/slne/mistra/api/plugin/MistraPlugin.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/event/PluginEventRegistryImpl.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/plugin/MistraPluginTest.kt`

**Interfaces:**
- Consumes: `PluginMeta` (Task 2), `MistraDispatchers` (Task 10).
- Produces:
  - `interface PluginEventRegistry { val node: EventNode<Event>; fun <T : Event> listen(type: Class<T>, listener: Consumer<T>): EventListener<T>; fun <T : Event> listen(listener: EventListener<T>): EventListener<T>; fun register(registrar: EventRegistrar) }`
  - `inline fun <reified T : Event> PluginEventRegistry.listen(noinline handler: (T) -> Unit): EventListener<T>`
  - `fun interface EventRegistrar { fun register(node: EventNode<Event>) }`
  - `interface ServerConfigView { val host: String; val port: Int; val authMode: String; val pluginsDirectory: Path }`
  - `interface PluginContext` (`@ApiStatus.Internal`) — `meta`, `dataDirectory`, `logger`, `events`, `coroutineContext`
  - `interface BootstrapContext` — `meta`, `dataDirectory`, `logger`, `serverConfig`
  - `interface MistraBootstrap { suspend fun bootstrap(context: BootstrapContext); fun createPlugin(context: BootstrapContext): MistraPlugin? }`
  - `abstract class MistraPlugin : CoroutineScope` — `meta`, `dataDirectory`, `logger`, `events`, `onInit`, `onStart`, `onStop`, `initContext`
  - `class PluginEventRegistryImpl(pluginName: String) : PluginEventRegistry` with `fun attach(parent: EventNode<Event>)`, `fun detach(parent: EventNode<Event>)`

- [ ] **Step 1: Write the event API**

```kotlin
package dev.slne.mistra.api.event

import net.minestom.server.event.Event
import net.minestom.server.event.EventNode

/**
 * A unit of listener registration a plugin can keep out of its lifecycle hooks.
 * Convention borrowed from surf-minestom-lobby. ADR-0010.
 */
fun interface EventRegistrar {
    fun register(node: EventNode<Event>)
}
```

```kotlin
package dev.slne.mistra.api.event

import net.minestom.server.event.Event
import net.minestom.server.event.EventListener
import net.minestom.server.event.EventNode
import java.util.function.Consumer

/**
 * One EventNode per plugin, attached under the global handler. Detaching that
 * single node unregisters everything the plugin ever registered. ADR-0010.
 *
 * Listeners are plain, blocking Minestom listeners. For async work call
 * `launch { }` inside the listener — that keeps the fire-and-forget semantics at
 * the call site, and avoids the trap where a suspending listener's
 * `isCancelled = true` silently does nothing.
 */
interface PluginEventRegistry {
    val node: EventNode<Event>

    fun <T : Event> listen(type: Class<T>, listener: Consumer<T>): EventListener<T>
    fun <T : Event> listen(listener: EventListener<T>): EventListener<T>
    fun register(registrar: EventRegistrar)
}

inline fun <reified T : Event> PluginEventRegistry.listen(
    noinline handler: (T) -> Unit,
): EventListener<T> = listen(T::class.java, handler)
```

- [ ] **Step 2: Write the contexts and plugin base**

```kotlin
package dev.slne.mistra.api.plugin

import java.nio.file.Path

/** Read-only view of the resolved server config. ADR-0012. */
interface ServerConfigView {
    val host: String
    val port: Int
    /** one of: offline, online, velocity, bungee */
    val authMode: String
    val pluginsDirectory: Path
}
```

```kotlin
package dev.slne.mistra.api.plugin

import dev.slne.mistra.api.event.PluginEventRegistry
import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import org.jetbrains.annotations.ApiStatus
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/** Everything the server injects into a [MistraPlugin] before its first hook. */
@ApiStatus.Internal
interface PluginContext {
    val meta: PluginMeta
    val dataDirectory: Path
    val logger: ComponentLogger
    val events: PluginEventRegistry
    val coroutineContext: CoroutineContext
}
```

```kotlin
package dev.slne.mistra.api.plugin

import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import java.nio.file.Path

/**
 * What a bootstrapper is handed. Runs BEFORE MinecraftServer.init(), so no
 * Minestom manager exists yet — MinecraftServer.getX() will fail. ADR-0006.
 *
 * Setting system properties here is legal and is the point: Minestom's
 * ServerFlag fields are `static final`, read at class-init, so this is the only
 * window in which they take effect.
 */
interface BootstrapContext {
    val meta: PluginMeta
    val dataDirectory: Path
    val logger: ComponentLogger
    val serverConfig: ServerConfigView
}
```

```kotlin
package dev.slne.mistra.api.plugin

/**
 * Declared as `bootstrapper:` in mistra-plugin.yml. Optional. ADR-0006.
 *
 * Lives on its own class, not on MistraPlugin, because at bootstrap time no
 * MinecraftServer manager exists and a plugin instance holding server state
 * would be observing a half-built server.
 */
interface MistraBootstrap {

    suspend fun bootstrap(context: BootstrapContext) {}

    /**
     * Optionally construct the plugin yourself — use this to pass constructor
     * arguments. Return null (the default) to let mistra instantiate the `main:`
     * class via its no-arg constructor.
     */
    fun createPlugin(context: BootstrapContext): MistraPlugin? = null
}
```

```kotlin
package dev.slne.mistra.api.plugin

import dev.slne.mistra.api.event.PluginEventRegistry
import kotlinx.coroutines.CoroutineScope
import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import org.jetbrains.annotations.ApiStatus
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/**
 * Base class for a mistra plugin. Declared as `main:` in mistra-plugin.yml.
 *
 * Three hooks, all optional, all suspend (ADR-0006):
 *   onInit  - after MinecraftServer.init(); the registration window
 *   onStart - after server.start(); every plugin's onInit has completed
 *   onStop  - before MinecraftServer.stopCleanly(); the server is still alive
 *
 * The plugin IS a CoroutineScope (ADR-0009): `launch { }` runs on the tick.
 * Its job is a child of a server-wide root job, so shutdown always cancels it.
 *
 * Do NOT touch meta/logger/events/launch from your constructor — the context is
 * injected immediately after construction, and doing so throws with a message
 * saying exactly this.
 */
abstract class MistraPlugin : CoroutineScope {

    private var pluginContext: PluginContext? = null

    private val context: PluginContext
        get() = checkNotNull(pluginContext) {
            "plugin context is not available yet — do not use plugin APIs from the constructor; " +
                "move the work into onInit()"
        }

    val meta: PluginMeta get() = context.meta

    /** `plugins/<name>/`, created before onInit. ADR-0013. */
    val dataDirectory: Path get() = context.dataDirectory

    val logger: ComponentLogger get() = context.logger

    val events: PluginEventRegistry get() = context.events

    final override val coroutineContext: CoroutineContext get() = context.coroutineContext

    open suspend fun onInit() {}
    open suspend fun onStart() {}
    open suspend fun onStop() {}

    @ApiStatus.Internal
    fun initContext(context: PluginContext) {
        check(pluginContext == null) { "plugin context already initialised for ${context.meta.name}" }
        pluginContext = context
    }
}
```

- [ ] **Step 3: Implement the event registry**

```kotlin
package dev.slne.mistra.server.event

import dev.slne.mistra.api.event.EventRegistrar
import dev.slne.mistra.api.event.PluginEventRegistry
import net.minestom.server.event.Event
import net.minestom.server.event.EventListener
import net.minestom.server.event.EventNode
import java.util.function.Consumer

/**
 * One node per plugin. ADR-0010: EventNode.removeChild detaches the whole
 * subtree, so [detach] is complete teardown with no listener bookkeeping.
 */
class PluginEventRegistryImpl(pluginName: String) : PluginEventRegistry {

    override val node: EventNode<Event> = EventNode.all("mistra:$pluginName")

    override fun <T : Event> listen(type: Class<T>, listener: Consumer<T>): EventListener<T> {
        val eventListener = EventListener.of(type, listener)
        node.addListener(eventListener)
        return eventListener
    }

    override fun <T : Event> listen(listener: EventListener<T>): EventListener<T> {
        node.addListener(listener)
        return listener
    }

    override fun register(registrar: EventRegistrar) = registrar.register(node)

    fun attach(parent: EventNode<Event>) = parent.addChild(node)

    fun detach(parent: EventNode<Event>) = parent.removeChild(node)
}
```

- [ ] **Step 4: Write the test**

```kotlin
package dev.slne.mistra.server.plugin

import dev.slne.mistra.api.plugin.MistraPlugin
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertTrue

class MistraPluginTest {

    private class TouchesContextInConstructor : MistraPlugin() {
        val captured: String = meta.name  // illegal: context not injected yet
    }

    @Test
    fun `touching the context from the constructor fails with a clear message`() {
        val ex = assertThrows<IllegalStateException> { TouchesContextInConstructor() }
        assertTrue(ex.message!!.contains("constructor"), ex.message)
    }

    private class WellBehaved : MistraPlugin()

    @Test
    fun `a plugin that does not touch the context constructs fine`() {
        WellBehaved()
    }
}
```

- [ ] **Step 5: Run**

Run: `./gradlew :mistra-server:test --tests '*MistraPluginTest*'`
Expected: PASS. (The first test's exception surfaces wrapped — if JUnit reports `ExceptionInInitializerError` or the cause nested, unwrap with `assertThrows<Throwable>` and walk `cause` until an `IllegalStateException` is found.)

- [ ] **Step 6: Commit**

```bash
git add mistra-api/src/main/kotlin/dev/slne/mistra/api \
        mistra-server/src/main/kotlin/dev/slne/mistra/server/event \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/plugin
git commit -m "feat: plugin API — lifecycle hooks, contexts, per-plugin event registry"
```

---

### Task 12: Discovery pipeline

Scans the plugins directory and produces one provider per plugin. [ADR-0007 discovery order, ADR-0005 loader hook]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/discovery/PluginProvider.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/discovery/PluginDiscovery.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/discovery/PluginDiscoveryTest.kt`

**Interfaces:**
- Consumes: `DescriptorLoader` (Task 2), `MistraPluginClassLoader` (Task 8), `PluginLoaderRunner` (Task 9).
- Produces:
  - `class PluginProvider(val meta: PluginMeta, val source: Path, val classLoader: MistraPluginClassLoader?, val dataDirectory: Path)` with `var bootstrap: MistraBootstrap?`, `var plugin: MistraPlugin?`, `var state: PluginState`, `var events: PluginEventRegistryImpl?`, `var job: CompletableJob?`, `var enteredStartHook: Boolean`
    (`classLoader` is nullable so Tasks 13 and 15 can be unit-tested without real jars.)
  - `enum class PluginState { DISCOVERED, BOOTSTRAPPED, CONSTRUCTED, INITIALISED, STARTED, STOPPED, DISABLED }`
  - `class PluginDiscovery(pluginsDirectory: Path, dataRoot: Path, parent: ClassLoader)` with `fun discover(): List<PluginProvider>`

- [ ] **Step 1: Write the failing test**

```kotlin
package dev.slne.mistra.server.discovery

import dev.slne.mistra.server.Fixtures
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginDiscoveryTest {

    private var discovered: List<PluginProvider> = emptyList()

    @AfterEach fun close() { discovered.forEach { it.classLoader.close() } }

    private fun stage(dir: Path, vararg fixtures: String): Path {
        val plugins = dir.resolve("plugins").createDirectories()
        fixtures.forEach { Fixtures.jar(it).copyTo(plugins.resolve("$it.jar")) }
        return plugins
    }

    @Test
    fun `discovers every valid jar`(@TempDir dir: Path) {
        val plugins = stage(dir, "alpha", "beta", "gamma")
        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()

        assertEquals(listOf("Alpha", "Beta", "Gamma"), discovered.map { it.meta.name }.sorted())
    }

    @Test
    fun `processes jars in sorted filename order`(@TempDir dir: Path) {
        val plugins = dir.resolve("plugins").createDirectories()
        // Copy in an order that differs from sorted order.
        Fixtures.jar("gamma").copyTo(plugins.resolve("z-gamma.jar"))
        Fixtures.jar("alpha").copyTo(plugins.resolve("a-alpha.jar"))
        Fixtures.jar("beta").copyTo(plugins.resolve("m-beta.jar"))

        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()

        assertEquals(listOf("Alpha", "Beta", "Gamma"), discovered.map { it.meta.name })
    }

    @Test
    fun `skips a non-jar file`(@TempDir dir: Path) {
        val plugins = stage(dir, "alpha")
        plugins.resolve("notes.txt").writeText("not a plugin")

        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()
        assertEquals(1, discovered.size)
    }

    @Test
    fun `skips a jar with no descriptor and keeps going`(@TempDir dir: Path) {
        val plugins = stage(dir, "alpha")
        java.util.jar.JarOutputStream(plugins.resolve("empty.jar").toFile().outputStream()).close()

        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()
        assertEquals(listOf("Alpha"), discovered.map { it.meta.name })
    }

    @Test
    fun `creates the data directory for each plugin`(@TempDir dir: Path) {
        val plugins = stage(dir, "alpha")
        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()

        assertTrue(discovered.single().dataDirectory.exists())
    }

    @Test
    fun `a missing plugins directory yields nothing and creates it`(@TempDir dir: Path) {
        val plugins = dir.resolve("plugins")
        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()

        assertTrue(discovered.isEmpty())
        assertTrue(plugins.exists())
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*PluginDiscoveryTest*'`
Expected: FAIL — `PluginDiscovery` unresolved.

- [ ] **Step 3: Implement**

```kotlin
package dev.slne.mistra.server.discovery

import dev.slne.mistra.api.plugin.MistraBootstrap
import dev.slne.mistra.api.plugin.MistraPlugin
import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.MistraPluginClassLoader
import dev.slne.mistra.server.event.PluginEventRegistryImpl
import kotlinx.coroutines.CompletableJob
import java.nio.file.Path

enum class PluginState { DISCOVERED, BOOTSTRAPPED, CONSTRUCTED, INITIALISED, STARTED, STOPPED, DISABLED }

/** Everything mistra knows about one discovered plugin, as it advances through the phases. */
class PluginProvider(
    val meta: PluginMeta,
    val source: Path,
    /** Nullable so the phase engine and teardown can be tested without real jars. */
    val classLoader: MistraPluginClassLoader?,
    val dataDirectory: Path,
) {
    var state: PluginState = PluginState.DISCOVERED
    var bootstrap: MistraBootstrap? = null
    var plugin: MistraPlugin? = null
    var events: PluginEventRegistryImpl? = null
    var job: CompletableJob? = null

    /** True once a start-side hook has been entered — gates whether onStop runs. ADR-0008. */
    var enteredStartHook: Boolean = false

    override fun toString() = "${meta.name} v${meta.version} [$state]"
}
```

```kotlin
package dev.slne.mistra.server.discovery

import dev.slne.mistra.server.classloader.MistraPluginClassLoader
import dev.slne.mistra.server.descriptor.DescriptorLoader
import dev.slne.mistra.server.descriptor.InvalidDescriptorException
import dev.slne.mistra.server.library.PluginLoaderRunner
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.io.path.createDirectories
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Scans the plugins directory one level deep and builds a provider per jar.
 *
 * Order is SORTED FILENAME, not filesystem enumeration order — `provides`
 * first-wins would otherwise be platform-dependent. ADR-0007.
 */
class PluginDiscovery(
    private val pluginsDirectory: Path,
    private val dataRoot: Path,
    private val parent: ClassLoader,
) {

    private val logger = LoggerFactory.getLogger(PluginDiscovery::class.java)

    fun discover(): List<PluginProvider> {
        pluginsDirectory.createDirectories()

        val jars = pluginsDirectory.listDirectoryEntries()
            .filter { it.isRegularFile() && it.extension.equals("jar", ignoreCase = true) }
            .sortedBy { it.name }

        return jars.mapNotNull { path ->
            try {
                buildProvider(path)
            } catch (e: InvalidDescriptorException) {
                logger.error("Could not load '{}': {}", path.name, e.message)
                null
            } catch (e: Exception) {
                logger.error("Could not load '{}'", path.name, e)
                null
            }
        }
    }

    private fun buildProvider(path: Path): PluginProvider {
        val meta = JarFile(path.toFile()).use { DescriptorLoader.load(it, path) }
        val dataDirectory = dataRoot.resolve(meta.name).createDirectories()

        // ADR-0005: the `loader:` class runs on a throwaway classloader, before the
        // real one exists, so its static state cannot leak into the plugin.
        val libraryLoader = PluginLoaderRunner.run(meta, path, dataDirectory, parent)

        val classLoader = MistraPluginClassLoader(meta, path, parent, libraryLoader)
        logger.info("Discovered {} v{}", meta.name, meta.version)
        return PluginProvider(meta, path, classLoader, dataDirectory)
    }
}
```

- [ ] **Step 4: Run**

Run: `./gradlew :mistra-server:test --tests '*PluginDiscoveryTest*'`
Expected: PASS, all six.

- [ ] **Step 5: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/discovery \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/discovery
git commit -m "feat: plugin discovery in deterministic filename order"
```

---

### Task 13: Phase engine, disable cascade and teardown

The heart of the lifecycle. Phase-major, dependency order, immediate cascade, teardown by how far the engine got. [ADR-0006, ADR-0008]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/lifecycle/PluginRegistry.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/lifecycle/PhaseEngine.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/lifecycle/PhaseEngineTest.kt`

**Interfaces:**
- Consumes: `PluginProvider`, `PluginState` (Task 12); `DependencyGraph`, `LoadOrderGraph` (Tasks 3-4).
- Produces:
  - `class PluginRegistry(providers: List<PluginProvider>)` with `fun resolve(phase: DependencyPhase): List<PluginProvider>`, `fun visibilityGraph(phase: DependencyPhase): DependencyGraph`, `fun disable(provider: PluginProvider, reason: String): List<PluginProvider>`, `fun dependentsOf(name: String): Set<String>`, `fun find(name: String): PluginProvider?`, `val all: List<PluginProvider>`, `val active: List<PluginProvider>`
  - `class PhaseEngine(registry: PluginRegistry, teardown: suspend (PluginProvider) -> Unit)` with `suspend fun runPhase(name: String, phase: DependencyPhase = DependencyPhase.PLUGIN, reversed: Boolean = false, continueOnFailure: Boolean = false, action: suspend (PluginProvider) -> Unit): List<Throwable>`

- [ ] **Step 1: Write the failing test**

```kotlin
package dev.slne.mistra.server.lifecycle

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.discovery.PluginState
import dev.slne.mistra.server.graph.TestDep
import dev.slne.mistra.server.graph.TestMeta
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhaseEngineTest {

    /** PluginProvider with no real classloader — the engine never touches one. */
    private fun provider(name: String, vararg deps: String): PluginProvider =
        PluginProvider(
            meta = TestMeta(name, deps.associateWith { TestDep(required = true) }),
            source = Path.of("$name.jar"),
            classLoader = null,
            dataDirectory = Path.of("data/$name"),
        )

    @Test
    fun `runs a phase in dependency order`() = runTest {
        val registry = PluginRegistry(listOf(provider("Beta", "Alpha"), provider("Alpha")))
        val engine = PhaseEngine(registry) { }
        val seen = mutableListOf<String>()

        engine.runPhase("onInit") { seen += it.meta.name }

        assertEquals(listOf("Alpha", "Beta"), seen)
    }

    @Test
    fun `reversed runs in reverse dependency order`() = runTest {
        val registry = PluginRegistry(listOf(provider("Beta", "Alpha"), provider("Alpha")))
        val engine = PhaseEngine(registry) { }
        val seen = mutableListOf<String>()

        engine.runPhase("onStop", reversed = true) { seen += it.meta.name }

        assertEquals(listOf("Beta", "Alpha"), seen)
    }

    @Test
    fun `a failure disables the plugin and its dependents before they run`() = runTest {
        val registry = PluginRegistry(
            listOf(provider("Alpha"), provider("Beta", "Alpha"), provider("Gamma")),
        )
        val engine = PhaseEngine(registry) { }
        val seen = mutableListOf<String>()

        engine.runPhase("onInit") { p ->
            seen += p.meta.name
            if (p.meta.name == "Alpha") error("boom")
        }

        assertEquals(listOf("Alpha", "Gamma"), seen, "Beta must never enter the hook")
        assertEquals(PluginState.DISABLED, registry.find("Alpha")!!.state)
        assertEquals(PluginState.DISABLED, registry.find("Beta")!!.state)
        assertEquals(PluginState.DISCOVERED, registry.find("Gamma")!!.state)
    }

    @Test
    fun `teardown is invoked for the failed plugin and its dependents`() = runTest {
        val registry = PluginRegistry(listOf(provider("Alpha"), provider("Beta", "Alpha")))
        val tornDown = mutableListOf<String>()
        val engine = PhaseEngine(registry) { tornDown += it.meta.name }

        engine.runPhase("onInit") { if (it.meta.name == "Alpha") error("boom") }

        assertEquals(setOf("Alpha", "Beta"), tornDown.toSet())
    }

    @Test
    fun `a disabled plugin is skipped by later phases`() = runTest {
        val registry = PluginRegistry(listOf(provider("Alpha"), provider("Beta")))
        val engine = PhaseEngine(registry) { }

        engine.runPhase("onInit") { if (it.meta.name == "Alpha") error("boom") }

        val seen = mutableListOf<String>()
        engine.runPhase("onStart") { seen += it.meta.name }
        assertEquals(listOf("Beta"), seen)
    }

    @Test
    fun `stop phase failures never abort the phase`() = runTest {
        val registry = PluginRegistry(listOf(provider("Alpha"), provider("Beta"), provider("Gamma")))
        val engine = PhaseEngine(registry) { }
        val seen = mutableListOf<String>()

        engine.runPhase("onStop", reversed = true, continueOnFailure = true) { p ->
            seen += p.meta.name
            if (p.meta.name == "Beta") error("boom")
        }

        assertEquals(setOf("Alpha", "Beta", "Gamma"), seen.toSet())
        assertTrue(registry.find("Alpha")!!.state != PluginState.DISABLED, "no cascade on shutdown")
    }

    @Test
    fun `dependentsOf is transitive`() {
        val registry = PluginRegistry(
            listOf(provider("Alpha"), provider("Beta", "Alpha"), provider("Gamma", "Beta")),
        )
        assertEquals(setOf("Beta", "Gamma"), registry.dependentsOf("Alpha"))
    }
}
```

`PluginProvider.classLoader` is already nullable (Task 12), which is what lets the engine be tested without real jars.

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*PhaseEngineTest*'`
Expected: FAIL — `PluginRegistry` unresolved.

- [ ] **Step 3: Implement the registry**

```kotlin
package dev.slne.mistra.server.lifecycle

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.discovery.PluginState
import dev.slne.mistra.server.graph.DependencyGraph
import dev.slne.mistra.server.graph.LoadOrderGraph
import org.slf4j.LoggerFactory

/**
 * The resolved plugin set: load order, visibility graphs, and the disable
 * cascade. The hard-dependency edges are retained after boot because ADR-0008
 * needs them at runtime, not only during startup.
 */
class PluginRegistry(providers: List<PluginProvider>) {

    private val logger = LoggerFactory.getLogger(PluginRegistry::class.java)
    private val byName = providers.associateBy { it.meta.name }.toMutableMap()

    /** name -> names that hard-depend on it, in either phase. */
    private val reverseHardDeps: Map<String, Set<String>> = buildMap<String, MutableSet<String>> {
        providers.forEach { provider ->
            DependencyPhase.entries.forEach { phase ->
                provider.meta.dependencies(phase)
                    .filterValues { it.required }
                    .keys
                    .forEach { target -> getOrPut(target) { mutableSetOf() } += provider.meta.name }
            }
        }
    }

    val all: List<PluginProvider> get() = byName.values.toList()
    val active: List<PluginProvider> get() = byName.values.filter { it.state != PluginState.DISABLED }

    fun find(name: String): PluginProvider? = byName[name]

    /** Load order for one phase, disabled plugins excluded. ADR-0007. */
    fun resolve(phase: DependencyPhase): List<PluginProvider> {
        val graph = LoadOrderGraph(phase)
        active.forEach { graph.add(it.meta) }
        return graph.order().mapNotNull { byName[it] }.filter { it.state != PluginState.DISABLED }
    }

    /** Visibility graph for one phase, disabled plugins excluded. ADR-0004. */
    fun visibilityGraph(phase: DependencyPhase): DependencyGraph =
        DependencyGraph(phase).apply { active.forEach { add(it.meta) } }

    /** Transitive set of plugins that hard-depend on [name]. */
    fun dependentsOf(name: String): Set<String> {
        val result = mutableSetOf<String>()
        val queue = ArrayDeque(reverseHardDeps[name].orEmpty())
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (result.add(next)) queue += reverseHardDeps[next].orEmpty()
        }
        return result
    }

    /**
     * Disables [provider] and everything that hard-depends on it. ADR-0008.
     * Returns every provider newly disabled, so the caller can tear each down.
     */
    fun disable(provider: PluginProvider, reason: String): List<PluginProvider> {
        val disabled = mutableListOf<PluginProvider>()

        if (provider.state != PluginState.DISABLED) {
            provider.state = PluginState.DISABLED
            disabled += provider
            logger.warn("Disabling {}: {}", provider.meta.name, reason)
        }

        dependentsOf(provider.meta.name)
            .mapNotNull { byName[it] }
            .filter { it.state != PluginState.DISABLED }
            .forEach { dependent ->
                dependent.state = PluginState.DISABLED
                disabled += dependent
                logger.warn("Disabling {} (requires {})", dependent.meta.name, provider.meta.name)
            }

        return disabled
    }
}
```

- [ ] **Step 4: Implement the phase engine**

```kotlin
package dev.slne.mistra.server.lifecycle

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.discovery.PluginProvider
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

/**
 * Runs one hook across every active plugin. ADR-0006: phase-major with a barrier
 * per hook, sequential in dependency order (reverse for onStop).
 *
 * ADR-0008: a start-side failure disables the plugin and its dependents
 * immediately, so a dependent never enters the current hook — its turn simply
 * never comes.
 */
class PhaseEngine(
    private val registry: PluginRegistry,
    /** Releases a disabled plugin's resources. See ADR-0008's teardown table. */
    private val teardown: suspend (PluginProvider) -> Unit,
) {

    private val logger = LoggerFactory.getLogger(PhaseEngine::class.java)

    suspend fun runPhase(
        name: String,
        phase: DependencyPhase = DependencyPhase.PLUGIN,
        reversed: Boolean = false,
        /** true for onStop: log and keep going, never cascade. ADR-0008. */
        continueOnFailure: Boolean = false,
        action: suspend (PluginProvider) -> Unit,
    ): List<Throwable> {
        val order = registry.resolve(phase).let { if (reversed) it.asReversed() else it }
        val failures = mutableListOf<Throwable>()

        for (provider in order) {
            // Re-check: an earlier failure in THIS phase may have disabled it.
            if (provider.state == dev.slne.mistra.server.discovery.PluginState.DISABLED) continue

            try {
                action(provider)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failures += e
                logger.error("{} failed {}", provider.meta.name, name, e)

                if (continueOnFailure) continue

                registry.disable(provider, "failed $name").forEach { disabled ->
                    runTeardownQuietly(disabled)
                }
            }
        }

        return failures
    }

    private suspend fun runTeardownQuietly(provider: PluginProvider) {
        try {
            teardown(provider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.error("Teardown of {} failed", provider.meta.name, e)
        }
    }
}
```

- [ ] **Step 5: Run**

Run: `./gradlew :mistra-server:test --tests '*PhaseEngineTest*'`
Expected: PASS, all seven.

- [ ] **Step 6: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/lifecycle \
        mistra-server/src/main/kotlin/dev/slne/mistra/server/discovery/PluginProvider.kt \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/lifecycle
git commit -m "feat: phase engine with disable cascade and teardown"
```

---

### Task 14: Server configuration

`server.yml` plus the override chain. [ADR-0012]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/config/ServerConfig.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/config/ConfigResolver.kt`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/config/ConfigResolverTest.kt`

**Interfaces:**
- Consumes: `ServerConfigView` (Task 11).
- Produces:
  - `data class ServerConfig(host, port, auth: AuthConfig, pluginsDirectory: String) : ServerConfigView`
  - `data class AuthConfig(mode: String, secret: String)`
  - `object ConfigResolver { fun resolve(configFile: Path, env: Map<String, String>, sysProps: Map<String, String>, cliArgs: Array<String>): ServerConfig }`

- [ ] **Step 1: Write the failing test**

```kotlin
package dev.slne.mistra.server.config

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.assertEquals

class ConfigResolverTest {

    private fun resolve(
        file: Path,
        env: Map<String, String> = emptyMap(),
        sys: Map<String, String> = emptyMap(),
        cli: Array<String> = emptyArray(),
    ) = ConfigResolver.resolve(file, env, sys, cli)

    @Test
    fun `writes and reads defaults when no file exists`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        val config = resolve(file)

        assertEquals("0.0.0.0", config.host)
        assertEquals(25565, config.port)
        assertEquals("offline", config.auth.mode)
        assertEquals(true, file.exists(), "a commented server.yml must be generated on first run")
    }

    @Test
    fun `reads values from the file`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("host: 127.0.0.1\nport: 30000\nauth:\n  mode: online\n")

        val config = resolve(file)
        assertEquals("127.0.0.1", config.host)
        assertEquals(30000, config.port)
        assertEquals("online", config.auth.mode)
    }

    @Test
    fun `env overrides the file`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("port: 30000\n")

        assertEquals(31000, resolve(file, env = mapOf("MISTRA_PORT" to "31000")).port)
    }

    @Test
    fun `system properties override env`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("port: 30000\n")

        val config = resolve(
            file,
            env = mapOf("MISTRA_PORT" to "31000"),
            sys = mapOf("mistra.port" to "32000"),
        )
        assertEquals(32000, config.port)
    }

    @Test
    fun `cli args override everything`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("port: 30000\n")

        val config = resolve(
            file,
            env = mapOf("MISTRA_PORT" to "31000"),
            sys = mapOf("mistra.port" to "32000"),
            cli = arrayOf("--port", "33000"),
        )
        assertEquals(33000, config.port)
    }

    @Test
    fun `velocity secret can come from the environment`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("auth:\n  mode: velocity\n")

        val config = resolve(file, env = mapOf("MISTRA_AUTH_SECRET" to "s3cret"))
        assertEquals("s3cret", config.auth.secret)
    }

    @Test
    fun `rejects an unknown auth mode`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("auth:\n  mode: banana\n")

        val ex = org.junit.jupiter.api.assertThrows<IllegalArgumentException> { resolve(file) }
        kotlin.test.assertTrue(ex.message!!.contains("banana"))
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew :mistra-server:test --tests '*ConfigResolverTest*'`
Expected: FAIL — `ConfigResolver` unresolved.

- [ ] **Step 3: Implement**

```kotlin
package dev.slne.mistra.server.config

import dev.slne.mistra.api.plugin.ServerConfigView
import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Setting
import java.nio.file.Path

@ConfigSerializable
data class AuthConfig(
    @Setting("mode") val mode: String = "offline",
    @Setting("secret") val secret: String = "",
)

@ConfigSerializable
data class ServerConfig(
    @Setting("host") override val host: String = "0.0.0.0",
    @Setting("port") override val port: Int = 25565,
    @Setting("auth") val auth: AuthConfig = AuthConfig(),
    @Setting("plugins-directory") val pluginsDirectoryName: String = "plugins",
) : ServerConfigView {

    override val authMode: String get() = auth.mode
    override val pluginsDirectory: Path get() = Path.of(pluginsDirectoryName)

    companion object {
        val AUTH_MODES = setOf("offline", "online", "velocity", "bungee")
    }
}
```

```kotlin
package dev.slne.mistra.server.config

import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists

/**
 * defaults < server.yml < env < system properties < CLI. Most explicit wins.
 * ADR-0012.
 */
object ConfigResolver {

    fun resolve(
        configFile: Path,
        env: Map<String, String> = System.getenv(),
        sysProps: Map<String, String> = System.getProperties()
            .entries.associate { it.key.toString() to it.value.toString() },
        cliArgs: Array<String> = emptyArray(),
    ): ServerConfig {
        val fromFile = loadOrCreate(configFile)
        val cli = parseCli(cliArgs)

        fun pick(vararg candidates: String?): String? = candidates.firstNotNullOfOrNull { it }

        // Highest precedence first.
        val host = pick(cli["host"], sysProps["mistra.host"], env["MISTRA_HOST"]) ?: fromFile.host
        val port = pick(cli["port"], sysProps["mistra.port"], env["MISTRA_PORT"])
            ?.toIntOrNull() ?: fromFile.port
        val mode = pick(cli["auth"], sysProps["mistra.auth.mode"], env["MISTRA_AUTH_MODE"])
            ?: fromFile.auth.mode
        val secret = pick(cli["auth-secret"], sysProps["mistra.auth.secret"], env["MISTRA_AUTH_SECRET"])
            ?: fromFile.auth.secret
        val pluginsDir = pick(cli["plugins"], sysProps["mistra.plugins"], env["MISTRA_PLUGINS"])
            ?: fromFile.pluginsDirectoryName

        require(mode.lowercase() in ServerConfig.AUTH_MODES) {
            "unknown auth mode '$mode'; expected one of ${ServerConfig.AUTH_MODES.sorted()}"
        }
        require(mode.lowercase() != "velocity" || secret.isNotBlank()) {
            "auth mode 'velocity' requires a forwarding secret " +
                "(server.yml auth.secret, MISTRA_AUTH_SECRET, or --auth-secret)"
        }

        return ServerConfig(host, port, AuthConfig(mode.lowercase(), secret), pluginsDir)
    }

    private fun loadOrCreate(configFile: Path): ServerConfig {
        val loader = YamlConfigurationLoader.builder()
            .path(configFile)
            .nodeStyle(NodeStyle.BLOCK)
            .indent(2)
            .defaultOptions { options ->
                options.serializers { it.registerAnnotatedObjects(objectMapperFactory()) }
                    .header(
                        "mistra server configuration.\n" +
                            "Every value can be overridden, lowest to highest precedence:\n" +
                            "  this file  <  MISTRA_* env vars  <  -Dmistra.* system properties  <  CLI args\n" +
                            "auth.mode: offline | online | velocity | bungee"
                    )
            }
            .build()

        if (!configFile.exists()) configFile.createParentDirectories()

        val node = loader.load()
        val config = node.get(ServerConfig::class.java) ?: ServerConfig()
        // Write back so a fresh install gets a documented file, and so new keys appear.
        node.set(ServerConfig::class.java, config)
        loader.save(node)
        return config
    }

    /** Supports `--key value` and `--key=value`. */
    private fun parseCli(args: Array<String>): Map<String, String> = buildMap {
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            if (arg.startsWith("--")) {
                val body = arg.removePrefix("--")
                if ("=" in body) {
                    put(body.substringBefore('='), body.substringAfter('='))
                } else if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                    put(body, args[i + 1]); i++
                }
            }
            i++
        }
    }
}
```

- [ ] **Step 4: Run**

Run: `./gradlew :mistra-server:test --tests '*ConfigResolverTest*'`
Expected: PASS, all seven.

- [ ] **Step 5: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/config \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/config
git commit -m "feat: server.yml with env, sysprop and CLI overrides"
```

---

### Task 15: Server boot

Wires everything into the sequence from `docs/adr/README.md`. [ADR-0001, ADR-0006, ADR-0008, ADR-0009]

**Files:**
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/MistraServer.kt`
- Create: `mistra-server/src/main/kotlin/dev/slne/mistra/server/Main.kt`
- Create: `mistra-server/src/main/resources/log4j2.xml`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/TeardownTest.kt`

**Interfaces:**
- Consumes: everything from Tasks 2-14.
- Produces:
  - `class MistraServer(config: ServerConfig)` with `suspend fun boot()`, `suspend fun shutdown()`
  - `fun main(args: Array<String>)`
  - `internal suspend fun teardown(provider: PluginProvider)`

- [ ] **Step 1: Write `log4j2.xml`**

```xml
<?xml version="1.0" encoding="UTF-8"?>
<Configuration status="WARN" shutdownHook="disable">
    <Appenders>
        <TerminalConsole name="Console">
            <PatternLayout pattern="%d{HH:mm:ss.SSS} [%t] %highlight{%-5level} %logger{1}: %msg%n%throwable"/>
        </TerminalConsole>
    </Appenders>
    <Loggers>
        <Root level="INFO">
            <AppenderRef ref="Console"/>
        </Root>
    </Loggers>
</Configuration>
```

- [ ] **Step 2: Implement the server**

```kotlin
package dev.slne.mistra.server

import dev.slne.mistra.api.coroutine.MistraDispatchers
import dev.slne.mistra.api.plugin.BootstrapContext
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.MistraBootstrap
import dev.slne.mistra.api.plugin.MistraPlugin
import dev.slne.mistra.api.plugin.PluginContext
import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.api.plugin.ServerConfigView
import dev.slne.mistra.api.event.PluginEventRegistry
import dev.slne.mistra.server.classloader.MistraClassLoaderStorage
import dev.slne.mistra.server.config.ServerConfig
import dev.slne.mistra.server.discovery.PluginDiscovery
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.discovery.PluginState
import dev.slne.mistra.server.event.PluginEventRegistryImpl
import dev.slne.mistra.server.lifecycle.PhaseEngine
import dev.slne.mistra.server.lifecycle.PluginRegistry
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeoutOrNull
import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import net.minestom.server.Auth
import net.minestom.server.MinecraftServer
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.createDirectories

class MistraServer(private val config: ServerConfig) {

    private val logger = LoggerFactory.getLogger(MistraServer::class.java)

    /** Parent of every plugin scope, so shutdown always cancels them. ADR-0009. */
    private val rootJob = SupervisorJob()

    private val storage = MistraClassLoaderStorage()
    private lateinit var registry: PluginRegistry
    private lateinit var engine: PhaseEngine
    private lateinit var minecraftServer: MinecraftServer
    private val stopping = AtomicBoolean(false)

    suspend fun boot() {
        val providers = PluginDiscovery(
            pluginsDirectory = config.pluginsDirectory,
            dataRoot = config.pluginsDirectory,
            parent = javaClass.classLoader,
        ).discover()

        registry = PluginRegistry(providers)
        engine = PhaseEngine(registry, ::teardown)

        dropUnresolvable(DependencyPhase.BOOTSTRAP)
        refreshGroups(DependencyPhase.BOOTSTRAP)
        runBootstrapPhase()

        // === MinecraftServer.init(auth) === ADR-0006
        minecraftServer = MinecraftServer.init(buildAuth())

        dropUnresolvable(DependencyPhase.PLUGIN)
        refreshGroups(DependencyPhase.PLUGIN)
        constructPlugins()

        engine.runPhase("onInit") { provider ->
            provider.enteredStartHook = true
            provider.plugin?.onInit()
            provider.state = PluginState.INITIALISED
        }

        // === server.start(host, port) === ADR-0006
        minecraftServer.start(config.host, config.port)

        engine.runPhase("onStart") { provider ->
            provider.plugin?.onStart()
            provider.state = PluginState.STARTED
        }

        logger.info(
            "Enabled {}/{} plugins. Listening on {}:{}",
            registry.active.size, registry.all.size, config.host, config.port,
        )
    }

    suspend fun shutdown() {
        if (!stopping.compareAndSet(false, true)) return
        logger.info("Shutting down")

        // onStop runs BEFORE stopCleanly() so the scheduler backing the tick
        // dispatchers is still alive. ADR-0006.
        val failures = engine.runPhase("onStop", reversed = true, continueOnFailure = true) { provider ->
            if (provider.enteredStartHook) provider.plugin?.onStop()
            provider.state = PluginState.STOPPED
        }

        registry.all.forEach { teardown(it) }

        if (failures.isNotEmpty()) {
            logger.warn("Shutdown completed with {} error(s)", failures.size)
        }

        MinecraftServer.stopCleanly()
    }

    /** ADR-0008's teardown table: release exactly what this plugin actually holds. */
    internal suspend fun teardown(provider: PluginProvider) {
        provider.job?.let { job ->
            job.cancel()
            withTimeoutOrNull(SCOPE_JOIN_TIMEOUT_MS) { job.join() }
                ?: logger.warn("Coroutines of {} did not finish within {}ms", provider.meta.name, SCOPE_JOIN_TIMEOUT_MS)
        }
        provider.job = null

        provider.events?.let { events ->
            runCatching { events.detach(MinecraftServer.getGlobalEventHandler()) }
                .onFailure { logger.debug("Could not detach event node for {}", provider.meta.name, it) }
        }
        provider.events = null

        provider.classLoader?.let { loader ->
            storage.unregister(loader)
            runCatching { loader.close() }
                .onFailure { logger.warn("Could not close classloader for {}", provider.meta.name, it) }
        }
    }

    private fun dropUnresolvable(phase: DependencyPhase) {
        val graph = registry.visibilityGraph(phase)
        registry.active.forEach { provider ->
            val missing = graph.missingRequired(provider.meta)
            if (missing.isNotEmpty()) {
                logger.error(
                    "Could not load '{}': missing required {} dependencies {}",
                    provider.meta.name, phase.name.lowercase(), missing,
                )
                registry.disable(provider, "missing required dependencies $missing")
            }
        }
    }

    private fun refreshGroups(phase: DependencyPhase) {
        val graph = registry.visibilityGraph(phase)
        registry.active.forEach { it.classLoader?.refreshGroup(storage, graph) }
    }

    private suspend fun runBootstrapPhase() {
        engine.runPhase("bootstrap", phase = DependencyPhase.BOOTSTRAP) { provider ->
            val className = provider.meta.bootstrapperClass ?: return@runPhase
            val loader = provider.classLoader ?: return@runPhase

            val instance = loader.loadClass(className)
                .getDeclaredConstructor()
                .apply { isAccessible = true }
                .newInstance() as MistraBootstrap

            provider.bootstrap = instance
            instance.bootstrap(bootstrapContext(provider))
            provider.state = PluginState.BOOTSTRAPPED
        }
    }

    private suspend fun constructPlugins() {
        engine.runPhase("construct") { provider ->
            val loader = provider.classLoader ?: return@runPhase

            val instance = provider.bootstrap?.createPlugin(bootstrapContext(provider))
                ?: loader.loadClass(provider.meta.mainClass)
                    .getDeclaredConstructor()
                    .apply { isAccessible = true }
                    .newInstance() as MistraPlugin

            val events = PluginEventRegistryImpl(provider.meta.name)
            events.attach(MinecraftServer.getGlobalEventHandler())

            val job = SupervisorJob(rootJob)
            provider.events = events
            provider.job = job
            provider.plugin = instance
            instance.initContext(pluginContext(provider, events, job))
            provider.state = PluginState.CONSTRUCTED
        }
    }

    private fun bootstrapContext(provider: PluginProvider) = object : BootstrapContext {
        override val meta: PluginMeta = provider.meta
        override val dataDirectory: Path = provider.dataDirectory
        override val logger: ComponentLogger = loggerFor(provider.meta)
        override val serverConfig: ServerConfigView = config
    }

    private fun pluginContext(
        provider: PluginProvider,
        registryImpl: PluginEventRegistryImpl,
        job: kotlinx.coroutines.CompletableJob,
    ) = object : PluginContext {
        override val meta: PluginMeta = provider.meta
        override val dataDirectory: Path = provider.dataDirectory
        override val logger: ComponentLogger = loggerFor(provider.meta)
        override val events: PluginEventRegistry = registryImpl
        override val coroutineContext: CoroutineContext =
            job +
                MistraDispatchers.Tick +
                CoroutineName(provider.meta.name) +
                CoroutineExceptionHandler { _, t ->
                    loggerFor(provider.meta).error("Unhandled coroutine exception", t)
                }
    }

    private fun loggerFor(meta: PluginMeta): ComponentLogger =
        ComponentLogger.logger(meta.loggerPrefix ?: meta.name)

    private fun buildAuth(): Auth = when (config.auth.mode) {
        "online" -> Auth.Online()
        "velocity" -> Auth.Velocity(config.auth.secret)
        "bungee" -> Auth.Bungee()
        else -> Auth.Offline()
    }

    private companion object {
        const val SCOPE_JOIN_TIMEOUT_MS = 5_000L
    }
}
```

Note `config.pluginsDirectory` is used as both the scan root and the data root, so a plugin named `Alpha` gets `plugins/Alpha/`. That is what ADR-0013 specifies.

- [ ] **Step 3: Implement `main`**

```kotlin
package dev.slne.mistra.server

import dev.slne.mistra.server.config.ConfigResolver
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.nio.file.Path
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val logger = LoggerFactory.getLogger("mistra")
    val config = try {
        ConfigResolver.resolve(Path.of("server.yml"), cliArgs = args)
    } catch (e: IllegalArgumentException) {
        logger.error("Invalid configuration: {}", e.message)
        exitProcess(1)
    }

    val server = MistraServer(config)

    Runtime.getRuntime().addShutdownHook(Thread({ runBlocking { server.shutdown() } }, "mistra-shutdown"))

    runBlocking {
        try {
            server.boot()
        } catch (e: Throwable) {
            logger.error("Fatal error during boot", e)
            server.shutdown()
            exitProcess(1)
        }
    }
}
```

Minestom registers its own shutdown hook when `minestom.shutdown-on-signal` is true (the default), and `stopCleanly()` is idempotent, so both hooks running is safe.

- [ ] **Step 4: Write the teardown test**

```kotlin
package dev.slne.mistra.server

import dev.slne.mistra.server.config.AuthConfig
import dev.slne.mistra.server.config.ServerConfig
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.graph.TestMeta
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertFalse

class TeardownTest {

    @Test
    fun `teardown cancels the plugin job`() = runTest {
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        val job = SupervisorJob()
        val provider = PluginProvider(TestMeta("Alpha"), Path.of("a.jar"), null, Path.of("data"))
            .apply { this.job = job }

        server.teardown(provider)

        assertFalse(job.isActive, "the plugin scope must be cancelled")
    }

    @Test
    fun `teardown is safe when the plugin holds nothing`() = runTest {
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        // A bootstrap-phase failure: no instance, no job, no events. ADR-0008.
        server.teardown(PluginProvider(TestMeta("Alpha"), Path.of("a.jar"), null, Path.of("data")))
    }
}
```

`teardown` is `internal`; add `testImplementation` visibility by keeping the test in the same module (it is) — Kotlin `internal` is module-scoped and the test source set shares the module's "friend" path under Gradle, so this compiles.

- [ ] **Step 5: Run the whole suite**

Run: `./gradlew build`
Expected: PASS.

- [ ] **Step 6: Commit**

```bash
git add mistra-server/src/main/kotlin/dev/slne/mistra/server/MistraServer.kt \
        mistra-server/src/main/kotlin/dev/slne/mistra/server/Main.kt \
        mistra-server/src/main/resources/log4j2.xml \
        mistra-server/src/test/kotlin/dev/slne/mistra/server/TeardownTest.kt
git commit -m "feat: server boot sequence, main entrypoint and teardown"
```

---

### Task 16: End-to-end boot test

Proves the whole pipeline against a real `MinecraftServer.init()` and real plugin jars. This is the task that catches integration mistakes the unit tests cannot.

**Files:**
- Create: `test-plugins/src/delta/kotlin/fixture/delta/DeltaPlugin.kt`
- Create: `test-plugins/src/delta/resources/mistra-plugin.yml`
- Modify: `test-plugins/build.gradle.kts`
- Test: `mistra-server/src/test/kotlin/dev/slne/mistra/server/EndToEndTest.kt`

**Interfaces:**
- Consumes: everything.
- Produces: a `delta.jar` fixture that records its hook order into a system property.

- [ ] **Step 1: Write the Kotlin fixture plugin**

```kotlin
package fixture.delta

import dev.slne.mistra.api.plugin.MistraPlugin

class DeltaPlugin : MistraPlugin() {

    override suspend fun onInit() {
        record("onInit")
        check(dataDirectory.toString().isNotEmpty())
        events.node // must exist by now
    }

    override suspend fun onStart() = record("onStart")

    override suspend fun onStop() = record("onStop")

    private fun record(hook: String) {
        val key = "mistra.test.hooks"
        System.setProperty(key, (System.getProperty(key) ?: "") + "$hook,")
    }
}
```

```yaml
# test-plugins/src/delta/resources/mistra-plugin.yml
name: Delta
version: 1.0.0
main: fixture.delta.DeltaPlugin
```

- [ ] **Step 2: Add the `delta` source set**

In `test-plugins/build.gradle.kts`, add the Kotlin plugin and a fourth fixture:

```kotlin
plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(25) }

val fixtures = listOf("alpha", "beta", "gamma", "delta")
```

and give `delta` the API on its compile classpath only — it must not bundle it:

```kotlin
dependencies {
    "betaCompileOnly"(sourceSets["alpha"].output)
    "deltaCompileOnly"(projects.mistraApi)
    "deltaCompileOnly"(libs.coroutines.core)
}
```

Because `DeltaPlugin` is Kotlin, `delta.jar` needs the Kotlin stdlib at runtime — it gets it from the app classloader, which is exactly the sharing ADR-0004 describes. No stdlib is bundled.

- [ ] **Step 3: Write the end-to-end test**

```kotlin
package dev.slne.mistra.server

import dev.slne.mistra.server.config.AuthConfig
import dev.slne.mistra.server.config.ServerConfig
import kotlinx.coroutines.runBlocking
import net.minestom.server.MinecraftServer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Boots the real pipeline. Uses a random high port so a developer's running
 * server does not collide with it.
 */
class EndToEndTest {

    @Test
    fun `boots, runs hooks in order, and shuts down`(@TempDir dir: Path) = runBlocking {
        System.clearProperty("mistra.test.hooks")

        val plugins = dir.resolve("plugins").createDirectories()
        listOf("alpha", "beta", "delta").forEach {
            Fixtures.jar(it).copyTo(plugins.resolve("$it.jar"))
        }

        val config = ServerConfig(
            host = "127.0.0.1",
            port = 0,                       // ephemeral: let the OS choose
            auth = AuthConfig("offline", ""),
            pluginsDirectoryName = plugins.toString(),
        )

        val server = MistraServer(config)
        try {
            server.boot()

            assertEquals("onInit,onStart,", System.getProperty("mistra.test.hooks"))
            assertTrue(plugins.resolve("Delta").exists(), "data directory must be created")
            assertTrue(
                MinecraftServer.getGlobalEventHandler().children.any { it.name == "mistra:Delta" },
                "the plugin's event node must be attached",
            )
        } finally {
            server.shutdown()
        }

        assertEquals("onInit,onStart,onStop,", System.getProperty("mistra.test.hooks"))
        assertTrue(
            MinecraftServer.getGlobalEventHandler().children.none { it.name == "mistra:Delta" },
            "the plugin's event node must be detached on teardown",
        )
    }
}
```

If `MinecraftServer` cannot be initialised twice in one JVM, this test must be the only one that boots a server. Should another boot test be needed later, isolate them with `@Execution(SAME_THREAD)` and a JUnit `@Order`, or fork a JVM per test class via `tasks.test { forkEvery = 1 }`.

- [ ] **Step 4: Run**

Run: `./gradlew :mistra-server:test --tests '*EndToEndTest*'`
Expected: PASS.

If `port = 0` is rejected by Minestom, use a fixed high port such as `45565` and accept the small collision risk in CI.

- [ ] **Step 5: Run everything and build the jar**

Run: `./gradlew build shadowJar`
Expected: PASS, and `mistra-server/build/libs/mistra.jar` exists.

- [ ] **Step 6: Manual smoke check**

```bash
mkdir -p /tmp/mistra-smoke/plugins
cp test-plugins/build/test-plugins/delta.jar /tmp/mistra-smoke/plugins/
cd /tmp/mistra-smoke && java -jar <repo>/mistra-server/build/libs/mistra.jar --port 45565
```

Expected: a generated `server.yml`, a log line `Enabled 1/1 plugins`, and the server listening. Ctrl-C should log the shutdown cleanly.

- [ ] **Step 7: Commit**

```bash
git add test-plugins mistra-server/src/test/kotlin/dev/slne/mistra/server/EndToEndTest.kt
git commit -m "test: end-to-end boot, hook ordering and teardown"
```

---

## Notes for the executor

- **Read the ADR each task cites before writing code.** The ADRs carry the *why*; this plan carries the *what*. Where they appear to disagree, the ADR wins — stop and say so.
- **Task 13 changes a type from Task 12** (`PluginProvider.classLoader` becomes nullable). That is called out in Task 13 Step 1. Re-run `PluginDiscoveryTest` after making it.
- **Versions in `libs.versions.toml` are best-known as of 2026-09-10.** If one fails to resolve, find the current stable on `repo1.maven.org` and fix the catalog — do not work around an unresolved dependency. Keep every `maven-resolver-*` artifact on the same version line.
- **The load-bearing test is `IsolationTest.an undeclared dependency's classes are NOT visible`.** If that ever starts passing for the wrong reason (e.g. a class resolving from the parent), the whole isolation story is void.

