package dev.slne.mistra.server.descriptor

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import org.junit.jupiter.api.AfterEach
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

    // DescriptorLoader.load() does not close the JarFile it's handed -- every real caller
    // (JarFile(path).use { ... }, or a classloader that keeps it open for its own lifetime)
    // owns and closes its own handle. jarWith() opens a JarFile per call and hands it off
    // uninspected, so the test fixture -- not the loader -- is responsible for closing them,
    // otherwise Windows keeps the underlying file locked and @TempDir cleanup fails afterward.
    private val openJars = mutableListOf<JarFile>()

    @AfterEach
    fun closeJars() {
        openJars.forEach { jar ->
            try {
                jar.close()
            } catch (_: Exception) {
                // best-effort cleanup; a close failure here must not fail the test
            }
        }
        openJars.clear()
    }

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
        return JarFile(path.toFile()).also { openJars += it }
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
    fun `rejects a plugin that provides its own name`(@TempDir dir: Path) {
        // An alias equal to the plugin's own name is a plausible typo that used to
        // reach Guava as a self-loop edge and abort the whole boot. ADR-0007: a bad
        // plugin is dropped, the rest of the server loads normally.
        val jar = jarWith(dir, "name: Alpha\nversion: 1.0.0\nmain: com.acme.X\nprovides: [Alpha]")
        val ex = assertThrows<InvalidDescriptorException> { DescriptorLoader.load(jar, dir) }
        assertTrue(ex.message!!.contains("itself"), ex.message)
    }

    @Test
    fun `rejects a missing required field`(@TempDir dir: Path) {
        val jar = jarWith(dir, "name: Alpha\nversion: 1.0.0")
        assertThrows<InvalidDescriptorException> { DescriptorLoader.load(jar, dir) }
    }
}
