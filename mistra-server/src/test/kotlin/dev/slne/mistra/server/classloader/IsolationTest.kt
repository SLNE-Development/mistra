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
        assertSame<Class<*>>(ClassNotFoundException::class.java, thrown.cause!!.javaClass)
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
