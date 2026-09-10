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

    private fun writeJarWithDescriptor(target: Path, descriptor: String) {
        ZipOutputStream(Files.newOutputStream(target)).use { zip ->
            zip.putNextEntry(ZipEntry(DescriptorLoader.DESCRIPTOR_NAME))
            zip.write(descriptor.toByteArray())
            zip.closeEntry()
        }
    }
}
