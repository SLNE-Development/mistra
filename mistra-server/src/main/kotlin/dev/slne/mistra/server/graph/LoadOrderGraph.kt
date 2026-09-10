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
            // ADR-0007's "anything requiring an alias runs after its real provider" is
            // delivered entirely by resolve() below, which maps a declared alias target
            // onto the providing plugin. An extra provider -> alias edge would only ever
            // fire when an alias collides with some real plugin's name, and would then
            // invent an ordering constraint nobody declared (and, for `provides:` naming
            // the plugin's own name, hand Guava a self-loop and abort the entire boot).

            for ((target, info) in meta.dependencies(phase)) {
                val resolved = resolve(target) ?: continue // unresolvable target: ADR-0007, ignore
                if (resolved == meta.name) continue

                when {
                    // `load: before` emits meta -> resolved. The edge a hard requirement
                    // implies runs the OTHER way (resolved -> meta), so a BEFORE edge is
                    // never implied by one: it is purely the hint, whatever `required`
                    // says, and ADR-0007's tie-break rule 1 must be able to discard it in
                    // preference to a genuine correctness constraint.
                    info.load == LoadOrder.BEFORE -> {
                        graph.putEdge(meta.name, resolved)
                        softEdges += meta.name to resolved
                    }
                    // `load: after` emits exactly the edge a hard requirement implies —
                    // so it is only a hint when nothing requires it.
                    info.load == LoadOrder.AFTER -> {
                        graph.putEdge(resolved, meta.name)
                        if (!info.required) softEdges += resolved to meta.name
                    }
                    info.required -> graph.putEdge(resolved, meta.name)
                }
            }
        }
    }
}
