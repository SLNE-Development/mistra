package dev.slne.mistra.server.classloader

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup

/**
 * The four-argument loadClass contract. ADR-0004.
 *
 * `checkGroup = false` is how cycle safety works: when a group delegates into a
 * peer it passes false, capping group recursion at one hop. Never pass true from
 * inside group delegation.
 */
interface ConfiguredPluginClassLoader {
    val meta: PluginMeta
    var group: PluginClassLoaderGroup?

    fun loadClass(name: String, resolve: Boolean, checkGroup: Boolean, checkLibraries: Boolean): Class<*>
}
