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
    fun `visibility reaches THROUGH a provides alias, not just to it`() {
        // Alpha -> Legacy(=Beta) -> Gamma. ADR-0004 promises graph reachability with
        // `provides` folded in, so Gamma must land in Alpha's classloader group.
        val alpha = TestMeta("Alpha", mapOf("Legacy" to TestDep()))
        val beta = TestMeta("Beta", mapOf("Gamma" to TestDep()), provides = listOf("Legacy"))
        val gamma = TestMeta("Gamma")
        val g = graph(alpha, beta, gamma)

        assertTrue(g.isTransitiveDependency(alpha, beta), "the alias itself resolves")
        assertTrue(g.isTransitiveDependency(alpha, gamma), "and reachability continues past it")
    }

    @Test
    fun `an alias claimed twice resolves first-wins in insertion order`() {
        // Discovery is filename-sorted (ADR-0007), which is what makes first-wins
        // deterministic: the FIRST claimant of `Legacy` owns it.
        val alpha = TestMeta("Alpha", mapOf("Legacy" to TestDep()))
        val beta = TestMeta("Beta", provides = listOf("Legacy"))
        val gamma = TestMeta("Gamma", provides = listOf("Legacy"))
        val g = graph(alpha, beta, gamma)

        assertTrue(g.isTransitiveDependency(alpha, beta))
        assertFalse(g.isTransitiveDependency(alpha, gamma), "the later claim on the alias is ignored")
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
