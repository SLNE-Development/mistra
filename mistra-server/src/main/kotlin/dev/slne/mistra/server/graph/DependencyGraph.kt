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

    private val graph: MutableGraph<String> = GraphBuilder.directed().allowsSelfLoops(true).build()

    /** alias -> real plugin name, from `provides` */
    private val aliases = mutableMapOf<String, String>()
    private val known = mutableSetOf<String>()

    fun add(meta: PluginMeta) {
        known += meta.name
        graph.addNode(meta.name)
        meta.provides.forEach { alias -> aliases.putIfAbsent(alias, meta.name) }

        meta.dependencies(phase).forEach { (target, info) ->
            if (info.joinClasspath) {
                graph.addNode(target)
                graph.putEdge(meta.name, target)
            }
        }
    }

    fun remove(name: String) {
        known -= name
        graph.removeNode(name)
        aliases.entries.removeIf { it.value == name }
    }

    /** True when [to] is reachable from [from], following `provides` aliases. */
    fun isTransitiveDependency(from: PluginMeta, to: PluginMeta): Boolean {
        if (!graph.nodes().contains(from.name)) return false
        val reachable = Graphs.reachableNodes(graph, from.name)
        if (from.name == to.name) return false
        if (to.name in reachable) return true
        return to.provides.any { alias -> alias in reachable }
    }

    /** Names of required dependencies that no known plugin provides. ADR-0007. */
    fun missingRequired(meta: PluginMeta): List<String> =
        meta.dependencies(phase)
            .filterValues { it.required }
            .keys
            .filterNot { it in known || it in aliases }
}
