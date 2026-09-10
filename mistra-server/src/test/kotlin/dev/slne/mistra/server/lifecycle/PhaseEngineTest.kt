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
    fun `the disable cascade follows a provides alias`() {
        // Alpha hard-depends on `Legacy`; Beta provides it. ADR-0008: when Beta dies,
        // Alpha cannot function and must be disabled too. `missingRequired` already
        // accepts the alias at boot, so every other consumer of `provides` has to agree.
        val alpha = PluginProvider(
            meta = TestMeta("Alpha", mapOf("Legacy" to TestDep(required = true))),
            source = Path.of("Alpha.jar"),
            classLoader = null,
            dataDirectory = Path.of("data/Alpha"),
        )
        val beta = PluginProvider(
            meta = TestMeta("Beta", provides = listOf("Legacy")),
            source = Path.of("Beta.jar"),
            classLoader = null,
            dataDirectory = Path.of("data/Beta"),
        )
        val registry = PluginRegistry(listOf(alpha, beta))

        assertEquals(setOf("Alpha"), registry.dependentsOf("Beta"))

        val disabled = registry.disable(beta, "failed onInit")

        assertEquals(PluginState.DISABLED, alpha.state, "the alias-mediated dependent must cascade")
        assertEquals(setOf("Alpha", "Beta"), disabled.map { it.meta.name }.toSet())
    }

    @Test
    fun `a real plugin name beats an alias claimed by someone else`() {
        // Gamma is a real plugin AND Beta claims `Gamma` as an alias. A dependency on
        // "Gamma" means the real Gamma — the same precedence LoadOrderGraph uses.
        val alpha = PluginProvider(
            meta = TestMeta("Alpha", mapOf("Gamma" to TestDep(required = true))),
            source = Path.of("Alpha.jar"),
            classLoader = null,
            dataDirectory = Path.of("data/Alpha"),
        )
        val beta = PluginProvider(
            meta = TestMeta("Beta", provides = listOf("Gamma")),
            source = Path.of("Beta.jar"),
            classLoader = null,
            dataDirectory = Path.of("data/Beta"),
        )
        val gamma = PluginProvider(
            meta = TestMeta("Gamma"),
            source = Path.of("Gamma.jar"),
            classLoader = null,
            dataDirectory = Path.of("data/Gamma"),
        )
        val registry = PluginRegistry(listOf(alpha, beta, gamma))

        assertEquals(setOf("Alpha"), registry.dependentsOf("Gamma"))
        assertEquals(emptySet(), registry.dependentsOf("Beta"))
    }

    @Test
    fun `dependentsOf is transitive`() {
        val registry = PluginRegistry(
            listOf(provider("Alpha"), provider("Beta", "Alpha"), provider("Gamma", "Beta")),
        )
        assertEquals(setOf("Beta", "Gamma"), registry.dependentsOf("Alpha"))
    }
}
