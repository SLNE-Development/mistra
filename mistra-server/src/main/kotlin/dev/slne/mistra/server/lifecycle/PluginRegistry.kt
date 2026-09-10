package dev.slne.mistra.server.lifecycle

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.discovery.PluginState
import dev.slne.mistra.server.graph.DependencyGraph
import dev.slne.mistra.server.graph.LoadOrderGraph
import org.slf4j.LoggerFactory

/**
 * The resolved plugin set: load order, visibility graphs, and the disable
 * cascade. The hard-dependency edges are retained after boot because ADR-0008
 * needs them at runtime, not only during startup.
 */
class PluginRegistry(providers: List<PluginProvider>) {

    private val logger = LoggerFactory.getLogger(PluginRegistry::class.java)
    private val byName = providers.associateBy { it.meta.name }.toMutableMap()

    /**
     * REAL plugin name -> names that hard-depend on it, in either phase.
     *
     * Keys are canonicalised through `provides`, because [dependentsOf] is looked up by
     * real plugin name: a dependency declared against an alias has to register its
     * dependent under the providing plugin, or the ADR-0008 cascade would silently skip
     * it and leave a plugin running against a dependency that never initialised.
     * `missingRequired` already accepts an alias as satisfying a requirement, so every
     * consumer of `provides` has to agree.
     *
     * Resolution is first-wins in discovery order (providers arrive filename-sorted,
     * ADR-0007), and a real plugin name beats an alias someone else claimed — the same
     * precedence [LoadOrderGraph] and [DependencyGraph] use.
     */
    private val reverseHardDeps: Map<String, Set<String>> = run {
        val names = providers.mapTo(LinkedHashSet()) { it.meta.name }
        val byAlias = buildMap {
            providers.forEach { p -> p.meta.provides.forEach { putIfAbsent(it, p.meta.name) } }
        }

        buildMap<String, MutableSet<String>> {
            providers.forEach { provider ->
                DependencyPhase.entries.forEach { phase ->
                    provider.meta.dependencies(phase)
                        .filterValues { it.required }
                        .keys
                        .forEach { target ->
                            val resolved = if (target in names) target else byAlias[target] ?: target
                            getOrPut(resolved) { mutableSetOf() } += provider.meta.name
                        }
                }
            }
        }
    }

    val all: List<PluginProvider> get() = byName.values.toList()
    val active: List<PluginProvider> get() = byName.values.filter { it.state != PluginState.DISABLED }

    fun find(name: String): PluginProvider? = byName[name]

    /** Load order for one phase, disabled plugins excluded. ADR-0007. */
    fun resolve(phase: DependencyPhase): List<PluginProvider> {
        val graph = LoadOrderGraph(phase)
        active.forEach { graph.add(it.meta) }
        return graph.order().mapNotNull { byName[it] }.filter { it.state != PluginState.DISABLED }
    }

    /** Visibility graph for one phase, disabled plugins excluded. ADR-0004. */
    fun visibilityGraph(phase: DependencyPhase): DependencyGraph =
        DependencyGraph(phase).apply { active.forEach { add(it.meta) } }

    /** Transitive set of plugins that hard-depend on [name]. */
    fun dependentsOf(name: String): Set<String> {
        val result = mutableSetOf<String>()
        val queue = ArrayDeque(reverseHardDeps[name].orEmpty())
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (result.add(next)) queue += reverseHardDeps[next].orEmpty()
        }
        return result
    }

    /**
     * Disables [provider] and everything that hard-depends on it. ADR-0008.
     * Returns every provider newly disabled, so the caller can tear each down.
     */
    fun disable(provider: PluginProvider, reason: String): List<PluginProvider> {
        val disabled = mutableListOf<PluginProvider>()

        if (provider.state != PluginState.DISABLED) {
            provider.state = PluginState.DISABLED
            disabled += provider
            logger.warn("Disabling {}: {}", provider.meta.name, reason)
        }

        dependentsOf(provider.meta.name)
            .mapNotNull { byName[it] }
            .filter { it.state != PluginState.DISABLED }
            .forEach { dependent ->
                dependent.state = PluginState.DISABLED
                disabled += dependent
                logger.warn("Disabling {} (requires {})", dependent.meta.name, provider.meta.name)
            }

        return disabled
    }
}
