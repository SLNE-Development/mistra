package dev.slne.mistra.server.graph

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import dev.slne.mistra.api.plugin.PluginMeta
import org.junit.jupiter.api.Test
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
    fun `an ordinary load-before edge is a hint and is dropped before a required edge`() {
        // ADR-0007 tie-break rule 1: an edge contributed ONLY by a `load:` hint is
        // preferred for removal over one implied by a hard-required dependency.
        //
        // `load: before` emits meta -> target; the required-implied edge runs the
        // OTHER way (target -> meta). So a BEFORE edge is never implied by a hard
        // dependency — it is always purely the hint, `required: true` or not.
        //
        //   Alpha -> Beta   from Alpha's `load: before` on Beta   (hint only)
        //   Beta  -> Gamma  from Gamma's hard requirement on Beta (correctness)
        //   Gamma -> Alpha  from Alpha's hard requirement on Gamma (correctness)
        val alpha = TestMeta(
            "Alpha",
            mapOf(
                "Beta" to TestDep(load = LoadOrder.BEFORE, required = true),
                "Gamma" to TestDep(load = LoadOrder.OMIT, required = true),
            ),
        )
        val beta = TestMeta("Beta")
        val gamma = TestMeta("Gamma", mapOf("Beta" to TestDep(load = LoadOrder.OMIT, required = true)))

        val graph = LoadOrderGraph(DependencyPhase.PLUGIN).apply { add(alpha); add(beta); add(gamma) }
        val result = graph.order()

        assertEquals(listOf("Alpha" to "Beta"), graph.removedEdges, "the hint edge is the victim")
        assertTrue(result.indexOf("Beta") < result.indexOf("Gamma"), "Gamma's hard requirement survived")
        assertTrue(result.indexOf("Gamma") < result.indexOf("Alpha"), "Alpha's hard requirement survived")
    }

    @Test
    fun `a provides alias naming a real plugin does not invent an ordering edge`() {
        // `provides` only means "anything requiring this alias runs after me", and that
        // is already delivered by resolving dependency targets through the alias map.
        // Beta claiming an alias that happens to be Alpha's real name must not order
        // Beta before Alpha — nobody declared that. ADR-0007.
        val alpha = TestMeta("Alpha")
        val beta = TestMeta("Beta", provides = listOf("Alpha"))
        val gamma = TestMeta("Gamma", mapOf("Beta" to TestDep(required = true)))

        val result = order(gamma, beta, alpha)

        assertEquals(listOf("Alpha", "Beta", "Gamma"), result)
    }

    @Test
    fun `a self-provides descriptor does not blow up the whole load order`() {
        // Guarded at descriptor level (see DescriptorLoaderTest), but the graph must
        // not be the thing that throws: ADR-0007 drops a bad plugin, it does not take
        // the server down. Guava's directed graph forbids self-loops.
        val alpha = TestMeta("Alpha", provides = listOf("Alpha"))
        assertEquals(listOf("Alpha", "Beta"), order(alpha, TestMeta("Beta")))
    }

    @Test
    fun `a three-way required cycle is broken deterministically and still orders`() {
        // Three mutually required plugins: every edge is a hard edge, forming a
        // complete directed graph on A, B, C (six edges: A<->B, B<->C, A<->C).
        // CycleBreaker.findCycles() enumerates all five simple cycles on that
        // graph (three 2-cycles, two 3-cycles), and breakCycles() removes one
        // still-intact edge per cycle, skipping any cycle an earlier removal
        // already broke — so the retry sort succeeds and CyclicLoadOrderException
        // is never thrown. Hand-traced expected removals (see task-4-report.md):
        // B->A, then C->A, then C->B; the remaining edges A->B, A->C, B->C are
        // acyclic and sort to [A, B, C].
        val a = TestMeta("A", mapOf("B" to TestDep(required = true), "C" to TestDep(required = true)))
        val b = TestMeta("B", mapOf("A" to TestDep(required = true), "C" to TestDep(required = true)))
        val c = TestMeta("C", mapOf("A" to TestDep(required = true), "B" to TestDep(required = true)))

        val expectedRemovedEdges = listOf("B" to "A", "C" to "A", "C" to "B")

        fun build() = LoadOrderGraph(DependencyPhase.PLUGIN).apply { add(a); add(b); add(c) }

        val graph1 = build()
        val result1 = graph1.order()

        assertEquals(listOf("A", "B", "C"), result1)
        assertEquals(expectedRemovedEdges, graph1.removedEdges)

        val graph2 = build()
        val result2 = graph2.order()

        assertEquals(result1, result2, "same input must yield a deterministic order")
        assertEquals(graph1.removedEdges, graph2.removedEdges, "same input must drop the same edges")
    }
}
