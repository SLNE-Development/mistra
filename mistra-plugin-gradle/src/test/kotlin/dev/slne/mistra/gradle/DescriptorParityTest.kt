package dev.slne.mistra.gradle

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.descriptor.DependencyBlock
import dev.slne.mistra.server.descriptor.DependencyEntry
import dev.slne.mistra.server.descriptor.DescriptorLoader
import dev.slne.mistra.server.descriptor.InvalidDescriptorException
import dev.slne.mistra.server.descriptor.PluginDescriptor
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail
import dev.slne.mistra.api.plugin.LoadOrder as ApiLoadOrder

/**
 * The two validators are deliberately separate copies (ADR-0016). This table is
 * what stops them drifting: every fixture runs through BOTH, and the test fails
 * if they disagree — including when a rule is added to one side only.
 */
private data class ParityCase(
    val label: String,
    val expectRejected: Boolean,
    val model: DescriptorModel,
    val descriptor: PluginDescriptor,
)

/**
 * Builds the same fixture in both shapes: [DescriptorModel] for the Gradle-side
 * validator, [PluginDescriptor] for the server's. One set of arguments, so a case
 * cannot accidentally describe two different plugins.
 */
private fun parityCase(
    label: String,
    expectRejected: Boolean,
    name: String = "Acme",
    version: String = "1.0.0",
    main: String = "com.acme.AcmePlugin",
    bootstrapper: String? = null,
    loader: String? = null,
    provides: List<String> = emptyList(),
    bootstrapDependencies: List<String> = emptyList(),
    pluginDependencies: List<String> = emptyList(),
) = ParityCase(
    label = label,
    expectRejected = expectRejected,
    model = DescriptorModel(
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
        bootstrapDependencies = bootstrapDependencies.map(::dependencyModel),
        pluginDependencies = pluginDependencies.map(::dependencyModel),
    ),
    descriptor = PluginDescriptor(
        nameField = name,
        versionField = version,
        mainField = main,
        bootstrapperClass = bootstrapper,
        loaderClass = loader,
        provides = provides,
        dependencyBlock = DependencyBlock(
            bootstrap = bootstrapDependencies.associateWith { DependencyEntry() },
            plugin = pluginDependencies.associateWith { DependencyEntry() },
        ),
    ),
)

private fun dependencyModel(name: String) =
    DependencyModel(name, LoadOrder.OMIT, required = true, joinClasspath = true)

/** The Gradle-side rejection message, or null when it accepted the fixture. */
private fun gradleRejection(model: DescriptorModel): String? = try {
    MistraDescriptorValidator.validate(model)
    null
} catch (e: InvalidPluginDescriptionException) {
    e.message ?: "<no message>"
}

/** The server-side rejection message, or null when it accepted the fixture. */
private fun serverRejection(descriptor: PluginDescriptor): String? = try {
    descriptor.validate()
    null
} catch (e: InvalidDescriptorException) {
    e.message ?: "<no message>"
}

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

        // `load` is genuinely omitted by the generator and resolved by the server
        // to ADR-0003's OMIT default. `required` and `join-classpath` are always
        // written explicitly by DescriptorWriter.writeSection (ADR-0016's
        // always-write rule), so these two assertions confirm the generator's own
        // defaults match ADR-0003 rather than exercising the server's fallback.
        val bar = meta.dependencies(DependencyPhase.PLUGIN).getValue("Bar")
        assertEquals(ApiLoadOrder.OMIT, bar.load)
        assertEquals(true, bar.required)
        assertEquals(true, bar.joinClasspath)
    }

    @Test
    fun `the server applies its own sub-field defaults when the generator's are absent`(@TempDir tmp: Path) {
        // The generator always writes `required`/`join-classpath` (ADR-0016's
        // always-write rule), so no generated descriptor can exercise the server's
        // `?: true` fallback. Hand-author one that omits them, so a regression in
        // DependencyEntry's defaults cannot pass unnoticed.
        val jarPath = tmp.resolve("defaults.jar")
        writeJarWithDescriptor(
            jarPath,
            """
            name: Acme
            version: 1.0.0
            main: com.acme.AcmePlugin
            dependencies:
              plugin:
                Bar: {}
            """.trimIndent(),
        )

        val meta = JarFile(jarPath.toFile()).use { DescriptorLoader.load(it, jarPath) }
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
        // The Gradle plugin refuses to generate it, exercised the way it really
        // runs — through a real build, not a direct call to the validator...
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

    /**
     * ADR-0016's actual guarantee: every rejection rule fires on BOTH sides.
     *
     * Each fixture is validated by `MistraDescriptorValidator` and by
     * `PluginDescriptor.validate()`, and the case fails if they disagree. That
     * catches the drift direction the TestKit cases above cannot see: a rule added
     * to `mistra-server` alone still leaves `mistra-plugin-gradle` green, the
     * author's build passes, and the server rejects the jar at start-up.
     *
     * Adding a rule to either validator means adding a case here.
     */
    @TestFactory
    fun `every shared rejection rule fires on both sides`(): List<DynamicTest> = listOf(
        // 1-3: the three required scalars.
        parityCase("blank name", expectRejected = true, name = ""),
        parityCase("blank version", expectRejected = true, version = ""),
        parityCase("blank main", expectRejected = true, main = ""),

        // 4: reserved names, which both sides lowercase before comparing.
        parityCase("reserved name 'mistra'", expectRejected = true, name = "mistra"),
        parityCase("reserved name 'Mistra' (mixed case)", expectRejected = true, name = "Mistra"),
        parityCase("reserved name 'minestom'", expectRejected = true, name = "minestom"),

        // 5: the name character class.
        parityCase("name with a space", expectRejected = true, name = "My Plugin"),
        parityCase("name with a slash", expectRejected = true, name = "acme/plugin"),

        // 6: reserved namespaces, on each of the three class-name fields.
        parityCase("main in dev.slne.mistra", expectRejected = true, main = "dev.slne.mistra.Sneaky"),
        parityCase("main in net.minestom", expectRejected = true, main = "net.minestom.Sneaky"),
        parityCase(
            "bootstrapper in dev.slne.mistra",
            expectRejected = true,
            bootstrapper = "dev.slne.mistra.Boot",
        ),
        parityCase(
            "bootstrapper in net.minestom",
            expectRejected = true,
            bootstrapper = "net.minestom.Boot",
        ),
        parityCase("loader in dev.slne.mistra", expectRejected = true, loader = "dev.slne.mistra.Loader"),
        parityCase("loader in net.minestom", expectRejected = true, loader = "net.minestom.Loader"),

        // 7: self-dependency, in each of ADR-0003's two sections.
        parityCase(
            "self-dependency in the bootstrap section",
            expectRejected = true,
            bootstrapDependencies = listOf("Acme"),
        ),
        parityCase(
            "self-dependency in the plugin section",
            expectRejected = true,
            pluginDependencies = listOf("Acme"),
        ),

        // 8: self-provides.
        parityCase("self-provides alias", expectRejected = true, provides = listOf("Acme")),

        // 9: a reserved name reached through `provides` rather than `name`.
        parityCase("reserved name in provides", expectRejected = true, provides = listOf("mistra")),
        parityCase(
            "provides alias with a space",
            expectRejected = true,
            provides = listOf("Other Plugin"),
        ),

        // 10: descriptors both sides must accept.
        parityCase("minimal valid descriptor", expectRejected = false),
        parityCase(
            "fully populated valid descriptor",
            expectRejected = false,
            name = "My_Plugin.v2-beta",
            version = "1.0.0-RC1",
            main = "com.acme.AcmePlugin",
            bootstrapper = "com.acme.AcmeBootstrap",
            loader = "com.acme.AcmeLoader",
            provides = listOf("Legacy", "Legacy.v1"),
            bootstrapDependencies = listOf("Foo"),
            pluginDependencies = listOf("Bar"),
        ),
    ).map { case ->
        DynamicTest.dynamicTest(case.label) {
            val gradleSide = gradleRejection(case.model)
            val serverSide = serverRejection(case.descriptor)

            if ((gradleSide != null) != (serverSide != null)) {
                fail(
                    "parity case '${case.label}': the two validators DISAGREE. " +
                        "mistra-plugin-gradle ${describe(gradleSide)}; " +
                        "mistra-server ${describe(serverSide)}. " +
                        "ADR-0016 keeps these as separate copies of ADR-0003's rules, so a " +
                        "rule added to one side must be added to the other — " +
                        "MistraDescriptorValidator and PluginDescriptor.validate()/NamespaceChecker.",
                )
            }

            assertEquals(
                case.expectRejected,
                gradleSide != null,
                "parity case '${case.label}': both validators agreed, but not with the table. " +
                    "Expected it to be ${if (case.expectRejected) "rejected" else "accepted"}; " +
                    "both ${if (gradleSide != null) "rejected it ($gradleSide)" else "accepted it"}.",
            )
        }
    }

    /**
     * The ONE deliberate asymmetry, and the reason it is not in the table above.
     *
     * `version` defaults from `project.version`, whose Gradle default is the literal
     * string "unspecified" — non-blank, so nothing else catches it. That is a
     * build-time smell; the server has no reason to care what Gradle's default is, so
     * the rule lives on the Gradle side only. Asserted here so the asymmetry is a
     * decision on the record rather than an accident nobody noticed.
     */
    @Test
    fun `the unspecified-version rule is intentionally Gradle-side only`() {
        val case = parityCase("version: unspecified", expectRejected = true, version = "unspecified")

        val gradleSide = gradleRejection(case.model)
            ?: fail("the Gradle-side validator must reject version 'unspecified', but accepted it")

        assertTrue(gradleSide.contains("unspecified"), gradleSide)
        assertTrue(
            gradleSide.contains("mistra { }") || gradleSide.contains("build script"),
            "the message must tell the author what to do, got: $gradleSide",
        )

        assertEquals(
            null,
            serverRejection(case.descriptor),
            "mistra-server must NOT gain this rule: 'unspecified' is Gradle's default for an " +
                "unset project version, not something the server's contract covers. If you added " +
                "it there on purpose, move this case into the parity table instead.",
        )

        // Mixed case too — Gradle only ever writes it lowercase, but the rule is
        // case-insensitive and a `version = "UNSPECIFIED"` in a build script is
        // exactly as useless in a descriptor.
        assertTrue(
            gradleRejection(
                parityCase("mixed case", expectRejected = true, version = "Unspecified").model,
            ) != null,
        )
    }

    private fun describe(rejection: String?): String =
        if (rejection != null) "REJECTED it (\"$rejection\")" else "accepted it"

    private fun writeJarWithDescriptor(target: Path, descriptor: String) {
        ZipOutputStream(Files.newOutputStream(target)).use { zip ->
            zip.putNextEntry(ZipEntry(DescriptorLoader.DESCRIPTOR_NAME))
            zip.write(descriptor.toByteArray())
            zip.closeEntry()
        }
    }
}
