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
    fun `a three-way required cycle is broken deterministically and still orders`() {
        // Three mutually required plugins: every edge is a hard edge, forming a
        // complete directed graph on A, B, C. CycleBreaker.findCycles() enumerates
        // every simple cycle here, and breakCycles() removes one still-connected
        // edge per cycle it finds — enough of them that the retry sort succeeds,
        // so CyclicLoadOrderException is never thrown. What actually matters is
        // that the result is a full, valid ordering and every dropped constraint
        // is accounted for.
        val a = TestMeta("A", mapOf("B" to TestDep(required = true), "C" to TestDep(required = true)))
        val b = TestMeta("B", mapOf("A" to TestDep(required = true), "C" to TestDep(required = true)))
        val c = TestMeta("C", mapOf("A" to TestDep(required = true), "B" to TestDep(required = true)))

        val declaredEdges = setOf("A" to "B", "A" to "C", "B" to "A", "B" to "C", "C" to "A", "C" to "B")

        fun build() = LoadOrderGraph(DependencyPhase.PLUGIN).apply { add(a); add(b); add(c) }

        val graph1 = build()
        val result1 = graph1.order()

        assertEquals(setOf("A", "B", "C"), result1.toSet())
        assertEquals(3, result1.size)
        assertTrue(graph1.removedEdges.isNotEmpty())
        assertTrue(graph1.removedEdges.all { it in declaredEdges })

        val graph2 = build()
        val result2 = graph2.order()

        assertEquals(result1, result2, "same input must yield a deterministic order")
        assertEquals(graph1.removedEdges, graph2.removedEdges, "same input must drop the same edges")
    }
}
