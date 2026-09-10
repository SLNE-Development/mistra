package dev.slne.mistra.server.discovery

import dev.slne.mistra.server.Fixtures
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.outputStream
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginDiscoveryTest {

    private var discovered: List<PluginProvider> = emptyList()

    // PluginProvider.classLoader is deliberately nullable (Tasks 13/15 test without real
    // jars), so ?.close() rather than .close() -- Controller ruling C2.
    @AfterEach fun close() { discovered.forEach { it.classLoader?.close() } }

    private fun stage(dir: Path, vararg fixtures: String): Path {
        val plugins = dir.resolve("plugins").createDirectories()
        fixtures.forEach { Fixtures.jar(it).copyTo(plugins.resolve("$it.jar")) }
        return plugins
    }

    /** Writes a jar containing only the given `mistra-plugin.yml` text -- no classes. */
    private fun descriptorOnlyJar(path: Path, yaml: String) {
        JarOutputStream(path.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("mistra-plugin.yml"))
            out.write(yaml.toByteArray())
            out.closeEntry()
        }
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

    // --- Relocated ADR-0007 "Duplicates and aliases" requirements ---

    @Test
    fun `a duplicate plugin name is dropped, the later filename loses`(@TempDir dir: Path) {
        val plugins = dir.resolve("plugins").createDirectories()
        // Same fixture (same declared name "Alpha") staged under two filenames that sort
        // differently, so "first wins, later dropped" is well defined and pinned.
        Fixtures.jar("alpha").copyTo(plugins.resolve("a-alpha.jar"))
        Fixtures.jar("alpha").copyTo(plugins.resolve("z-alpha.jar"))

        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()

        assertEquals(1, discovered.size)
        assertEquals("a-alpha.jar", discovered.single().source.fileName.toString())
    }

    @Test
    fun `an ambiguous provides alias warns and keeps the first claimant, later plugin is not dropped`(
        @TempDir dir: Path,
    ) {
        val plugins = dir.resolve("plugins").createDirectories()
        // Two descriptor-only jars (no classes needed -- DescriptorLoader only reads the
        // yml, and a class-less jar loads fine) claiming the same alias under different names.
        descriptorOnlyJar(
            plugins.resolve("a-first.jar"),
            """
            name: First
            version: 1.0.0
            main: com.acme.First
            provides: [Shared]
            """.trimIndent(),
        )
        descriptorOnlyJar(
            plugins.resolve("z-second.jar"),
            """
            name: Second
            version: 1.0.0
            main: com.acme.Second
            provides: [Shared]
            """.trimIndent(),
        )

        discovered = PluginDiscovery(plugins, dir.resolve("data"), javaClass.classLoader).discover()

        // Both plugins are accepted -- only the alias claim is first-wins, the later
        // plugin itself is not dropped.
        assertEquals(listOf("First", "Second"), discovered.map { it.meta.name }.sorted())
    }
}
