package dev.slne.mistra.server.graph

import com.google.common.graph.GraphBuilder
import com.google.common.graph.Graphs
import com.google.common.graph.MutableGraph
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.PluginMeta

/**
 * Which plugins may see which other plugins' classes, for one lifecycle phase.
 * Queried by reachability so transitive dependencies are visible. ADR-0004, ADR-0007.
 *
 * Only dependencies with `join-classpath: true` produce an edge; the load-order
 * graph is built separately from the same declarations. See [LoadOrderGraph].
 */
@Suppress("UnstableApiUsage")
class DependencyGraph(private val phase: DependencyPhase) {

    /**
     * Metas as handed in, in insertion order. Edges are built lazily from these on the
     * first query — mirroring [LoadOrderGraph] — because an edge's real endpoint is only
     * knowable once every `provides` claim has been seen. Adding the DECLARED target
     * instead would terminate the edge on a dangling alias node with no outgoing edges,
     * and reachability would stop one hop short of a transitive dependency ADR-0004
     * promises is visible.
     */
    private val pending = mutableListOf<PluginMeta>()

    /** Non-null once built; dropped back to null by [add]/[remove]. */
    private var graph: MutableGraph<String>? = null
    private var known: Set<String> = emptySet()

    /** alias -> real plugin name, from `provides`. First claimant wins. */
    private var aliases: Map<String, String> = emptyMap()

    fun add(meta: PluginMeta) {
        pending += meta
        graph = null
    }

    fun remove(name: String) {
        if (pending.removeIf { it.name == name }) graph = null
    }

    /**
     * `provides` resolution is **first-wins in insertion order**, and discovery is
     * filename-sorted (ADR-0007), which is what makes that deterministic. A real plugin
     * name always beats an alias someone else claimed — same precedence as
     * [LoadOrderGraph].
     */
    private fun resolveGraph(): MutableGraph<String> {
        graph?.let { return it }

        val names = pending.mapTo(LinkedHashSet()) { it.name }
        val byAlias = buildMap {
            pending.forEach { meta -> meta.provides.forEach { putIfAbsent(it, meta.name) } }
        }

        // Self-loops stay legal here: a plugin may declare a dependency on an alias it
        // also claims, and reachability rejects `from == to` anyway. ADR-0007 drops a bad
        // plugin — the graph must not be what throws.
        val built = GraphBuilder.directed().allowsSelfLoops(true).build<String>()
        for (meta in pending) {
            built.addNode(meta.name)
            for ((target, info) in meta.dependencies(phase)) {
                if (!info.joinClasspath) continue
                val resolved = if (target in names) target else byAlias[target] ?: continue
                built.putEdge(meta.name, resolved)
            }
        }

        known = names
        aliases = byAlias
        graph = built
        return built
    }

    /** True when [to] is reachable from [from], following `provides` aliases. */
    fun isTransitiveDependency(from: PluginMeta, to: PluginMeta): Boolean {
        val g = resolveGraph()
        if (from.name == to.name) return false
        if (from.name !in g.nodes()) return false
        // Every edge now terminates on a real plugin name, so plain reachability is the
        // whole answer — aliases were folded in when the edges were built.
        return to.name in Graphs.reachableNodes(g, from.name)
    }

    /** Names of required dependencies that no known plugin provides. ADR-0007. */
    fun missingRequired(meta: PluginMeta): List<String> {
        resolveGraph()
        return meta.dependencies(phase)
            .filterValues { it.required }
            .keys
            .filterNot { it in known || it in aliases }
    }
}
