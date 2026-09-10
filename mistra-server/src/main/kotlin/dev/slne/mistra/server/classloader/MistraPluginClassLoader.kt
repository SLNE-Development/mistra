package dev.slne.mistra.server.classloader

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.group.ClassLoaderAccess
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup
import dev.slne.mistra.server.graph.DependencyGraph
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path
import java.util.Collections
import java.util.Enumeration

/**
 * A plugin's classloader. ADR-0004.
 *
 * Lookup order: parent (app loader: Minestom, Kotlin, mistra-api) -> own jar ->
 * own libraries -> group. The library loader is a SIBLING, not a parent, so a
 * plugin's libraries never shadow the platform.
 */
class MistraPluginClassLoader(
    override val meta: PluginMeta,
    source: Path,
    parent: ClassLoader,
    private val libraryLoader: URLClassLoader?,
) : SimplePluginClassLoader(meta.name, source, parent), ConfiguredPluginClassLoader {

    override var group: PluginClassLoaderGroup? = null

    override fun loadClass(name: String, resolve: Boolean): Class<*> =
        loadClass(name, resolve, checkGroup = true, checkLibraries = true)

    override fun loadClass(
        name: String,
        resolve: Boolean,
        checkGroup: Boolean,
        checkLibraries: Boolean,
    ): Class<*> {
        // 1 + 2: parent, then own jar (standard URLClassLoader delegation).
        try {
            val found = super<SimplePluginClassLoader>.loadClass(name, resolve)
            // When we are being consulted as a peer (checkGroup == false) we may only
            // answer with classes we actually own; otherwise every peer would happily
            // re-answer with a parent class and defeat the search.
            if (checkGroup || found.classLoader === this) return found
        } catch (_: ClassNotFoundException) {
            // fall through
        }

        // 3: own libraries.
        if (checkLibraries && libraryLoader != null) {
            try {
                return libraryLoader.loadClass(name)
            } catch (_: ClassNotFoundException) {
                // fall through
            }
        }

        // 4: the group — one hop only.
        if (checkGroup) {
            val currentGroup = checkNotNull(group) {
                "classloader group for ${meta.name} is not initialised; call refreshGroup first"
            }
            currentGroup.getClassByName(name, resolve, this)?.let { return it }
        }

        throw ClassNotFoundException(name)
    }

    /** Own jar, then own libraries. Never the group. ADR-0004. */
    override fun getResource(name: String): URL? =
        findResource(name) ?: libraryLoader?.getResource(name)

    override fun getResources(name: String): Enumeration<URL> {
        val urls = ArrayList<URL>()
        findResources(name).asIterator().forEachRemaining(urls::add)
        libraryLoader?.getResources(name)?.asIterator()?.forEachRemaining(urls::add)
        return Collections.enumeration(urls)
    }

    /**
     * (Re)builds this plugin's group from a resolved dependency graph. Called once
     * per phase, because bootstrap and plugin dependencies can differ. ADR-0004.
     */
    fun refreshGroup(storage: MistraClassLoaderStorage, graph: DependencyGraph) {
        if (meta.hasOpenClassloader) {
            if (group == null) group = storage.registerOpenGroup(this)
            return
        }

        group?.let { storage.unregister(this) }

        val access = ClassLoaderAccess { candidate ->
            graph.isTransitiveDependency(meta, candidate.meta)
        }
        group = storage.registerAccessBackedGroup(this, access)
    }

    override fun close() {
        try { libraryLoader?.close() } finally { super.close() }
    }

    companion object {
        init { registerAsParallelCapable() }
    }
}
