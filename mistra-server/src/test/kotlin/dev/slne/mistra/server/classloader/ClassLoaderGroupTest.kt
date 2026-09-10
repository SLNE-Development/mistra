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
