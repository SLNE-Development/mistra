package dev.slne.mistra.server.graph

import com.google.common.graph.GraphBuilder
import com.google.common.graph.MutableGraph
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import dev.slne.mistra.api.plugin.PluginMeta
import org.slf4j.LoggerFactory

class CyclicLoadOrderException(val cycles: List<List<String>>) :
    Exception("cyclic plugin load order: " + cycles.joinToString("; ") { it.joinToString(" -> ") })

/**
 * Who runs first, for one lifecycle phase. Built separately from [DependencyGraph]
 * because "load before me" and "I need your classes" are different questions.
 * ADR-0007.
 *
 * An edge `x -> y` means x runs before y.
 */
@Suppress("UnstableApiUsage")
class LoadOrderGraph(private val phase: DependencyPhase) {

    private val logger = LoggerFactory.getLogger(LoadOrderGraph::class.java)
    private val graph: MutableGraph<String> = GraphBuilder.directed().build()
    private val pending = mutableListOf<PluginMeta>()
    private val softEdges = mutableSetOf<Pair<String, String>>()

    val removedEdges: List<Pair<String, String>> get() = breaker?.removed.orEmpty()
    private var breaker: CycleBreaker? = null

    fun add(meta: PluginMeta) {
        graph.addNode(meta.name)
        pending += meta
    }

    /**
     * With a complete simple-cycle enumeration, [CyclicLoadOrderException] should
     * never actually be thrown here — every cycle contributes at least one removed
     * edge, which is enough to make the retry acyclic. The branch stays as defence
     * against an incomplete enumeration; ADR-0007 mandates that a still-cyclic retry
     * is fatal, so don't mistake this for dead code.
     */
    fun order(): List<String> {
        buildEdges()

        return try {
            TopologicalSorter.sort(graph)
        } catch (_: GraphCycleException) {
            val cycleBreaker = CycleBreaker(graph, softEdges).also { breaker = it }
            val cycles = cycleBreaker.breakCycles()
            cycleBreaker.removed.forEach { (from, to) ->
                logger.warn("Dropped load-order constraint {} -> {} to break a dependency cycle", from, to)
            }
            try {
                TopologicalSorter.sort(graph)
            } catch (_: GraphCycleException) {
                throw CyclicLoadOrderException(cycles)
            }
        }
    }

    private fun buildEdges() {
        val known = pending.associateBy { it.name }
        val byAlias = buildMap {
            pending.forEach { meta -> meta.provides.forEach { putIfAbsent(it, meta.name) } }
        }

        fun resolve(target: String): String? = when {
            target in known -> target
            else -> byAlias[target]
        }

        for (meta in pending) {
            // `provides` alias -> real provider, so anything needing the alias runs after it.
            meta.provides.forEach { alias -> if (alias in known) graph.putEdge(meta.name, alias) }

            for ((target, info) in meta.dependencies(phase)) {
                val resolved = resolve(target) ?: continue // unresolvable target: ADR-0007, ignore
                if (resolved == meta.name) continue

                val fromHintOnly = info.load != LoadOrder.OMIT && !info.required

                when {
                    info.load == LoadOrder.BEFORE -> {
                        graph.putEdge(meta.name, resolved)
                        if (fromHintOnly) softEdges += meta.name to resolved
                    }
                    info.load == LoadOrder.AFTER -> {
                        graph.putEdge(resolved, meta.name)
                        if (fromHintOnly) softEdges += resolved to meta.name
                    }
                    info.required -> graph.putEdge(resolved, meta.name)
                }
            }
        }
    }
}
