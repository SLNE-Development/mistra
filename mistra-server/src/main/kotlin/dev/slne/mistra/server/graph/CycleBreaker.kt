package dev.slne.mistra.server.graph

import com.google.common.graph.MutableGraph

/**
 * Finds simple cycles and removes ONE edge per cycle, deterministically.
 * ADR-0007: prefer discarding an edge contributed only by a `load:` hint over
 * one implied by a hard-required dependency; among equals, drop the edge whose
 * (from, to) pair sorts last. Removing one edge per cycle rather than all of
 * them keeps the discarded constraint set minimal, which is why overlapping
 * cycles can survive the first pass and the caller must retry exactly once.
 */
@Suppress("UnstableApiUsage")
class CycleBreaker(
    private val graph: MutableGraph<String>,
    /** Edges that came only from a `load:` hint — preferred removal candidates. */
    private val softEdges: Set<Pair<String, String>>,
) {

    val removed = mutableListOf<Pair<String, String>>()

    /** All simple cycles, as node lists. Johnson-style DFS over the current graph. */
    fun findCycles(): List<List<String>> {
        val cycles = mutableListOf<List<String>>()
        val seen = mutableSetOf<List<String>>()
        val path = ArrayList<String>()
        val onPath = mutableSetOf<String>()

        fun dfs(node: String) {
            path += node
            onPath += node
            for (next in graph.successors(node).sorted()) {
                if (next in onPath) {
                    val cycle = path.subList(path.indexOf(next), path.size).toList()
                    val canonical = canonicalise(cycle)
                    if (seen.add(canonical)) cycles += canonical
                } else if (path.size < graph.nodes().size + 1) {
                    dfs(next)
                }
            }
            path.removeLast()
            onPath -= node
        }

        graph.nodes().sorted().forEach { if (it !in onPath) dfs(it) }
        return cycles
    }

    /** Rotate a cycle so it starts at its smallest node — makes duplicates comparable. */
    private fun canonicalise(cycle: List<String>): List<String> {
        val pivot = cycle.indexOf(cycle.min())
        return cycle.subList(pivot, cycle.size) + cycle.subList(0, pivot)
    }

    /** Removes one edge from each cycle. Returns the cycles it acted on. */
    fun breakCycles(): List<List<String>> {
        val cycles = findCycles()
        for (cycle in cycles) {
            val edges = cycle.indices.map { i -> cycle[i] to cycle[(i + 1) % cycle.size] }
                .filter { graph.hasEdgeConnecting(it.first, it.second) }
            if (edges.size < cycle.size) continue // already broken by an earlier removal

            val victim = edges
                .sortedWith(
                    compareByDescending<Pair<String, String>> { it in softEdges }
                        .thenByDescending { it.first }
                        .thenByDescending { it.second },
                )
                .first()

            graph.removeEdge(victim.first, victim.second)
            removed += victim
        }
        return cycles
    }
}
