package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader

/**
 * One plugin's frozen peer list, filtered by an access predicate derived from the
 * resolved dependency graph. ADR-0004.
 */
class StaticClassLoaderGroup(
    loaders: MutableList<ConfiguredPluginClassLoader>,
    access: ClassLoaderAccess,
    private val owner: ConfiguredPluginClassLoader,
) : SimpleListClassLoaderGroup(loaders, access) {

    override fun add(loader: ConfiguredPluginClassLoader) {
        if (loader !== owner && access.canAccess(loader)) super.add(loader)
    }
}
