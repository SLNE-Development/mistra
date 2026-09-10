package dev.slne.mistra.server.graph

import com.google.common.graph.Graph

class GraphCycleException(val remaining: Set<String>) :
    Exception("cyclic graph, unresolved nodes: ${remaining.sorted()}")

/**
 * Kahn's algorithm. Ties are broken by natural order so the result is stable
 * regardless of insertion order — ADR-0006 values determinism over parallelism,
 * and that is worthless if the order itself wobbles.
 */
@Suppress("UnstableApiUsage")
object TopologicalSorter {

    fun sort(graph: Graph<String>): List<String> {
        val inDegree = graph.nodes().associateWith { graph.predecessors(it).size }.toMutableMap()
        val ready = java.util.PriorityQueue<String>()
        inDegree.filterValues { it == 0 }.keys.forEach(ready::add)

        val sorted = ArrayList<String>(graph.nodes().size)
        while (ready.isNotEmpty()) {
            val node = ready.poll()
            sorted += node
            for (successor in graph.successors(node).sorted()) {
                val next = inDegree.getValue(successor) - 1
                inDegree[successor] = next
                if (next == 0) ready += successor
            }
        }

        if (sorted.size != graph.nodes().size) {
            throw GraphCycleException(graph.nodes() - sorted.toSet())
        }
        return sorted
    }
}
