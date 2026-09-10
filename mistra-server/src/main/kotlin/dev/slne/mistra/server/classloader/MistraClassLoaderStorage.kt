package dev.slne.mistra.server.classloader

import dev.slne.mistra.server.classloader.group.ClassLoaderAccess
import dev.slne.mistra.server.classloader.group.GlobalClassLoaderGroup
import dev.slne.mistra.server.classloader.group.LockingClassLoaderGroup
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup
import dev.slne.mistra.server.classloader.group.StaticClassLoaderGroup

/**
 * Owns every classloader group. An instance, not a global static, so tests can
 * build one per case. ADR-0004.
 */
class MistraClassLoaderStorage {

    private val globalGroup = GlobalClassLoaderGroup()
    private val groups = mutableListOf<PluginClassLoaderGroup>(globalGroup)

    /** `has-open-classloader: true`: the plugin's group IS the global group. */
    @Synchronized
    fun registerOpenGroup(loader: ConfiguredPluginClassLoader): PluginClassLoaderGroup {
        linkIntoExistingGroups(loader)
        globalGroup.add(loader)
        return globalGroup
    }

    /** The normal path: a frozen snapshot filtered by [access]. */
    @Synchronized
    fun registerAccessBackedGroup(
        loader: ConfiguredPluginClassLoader,
        access: ClassLoaderAccess,
    ): PluginClassLoaderGroup {
        val visible = globalGroup.loaders.filter { it !== loader && access.canAccess(it) }.toMutableList()
        val group = LockingClassLoaderGroup(StaticClassLoaderGroup(visible, access, loader))

        linkIntoExistingGroups(loader)
        globalGroup.add(loader)
        groups += group
        return group
    }

    @Synchronized
    fun unregister(loader: ConfiguredPluginClassLoader) {
        groups.forEach { it.remove(loader) }
        globalGroup.remove(loader)
    }

    /** Make this loader visible to every already-registered group that accepts it. */
    private fun linkIntoExistingGroups(loader: ConfiguredPluginClassLoader) {
        groups.forEach { group -> if (group.access.canAccess(loader)) group.add(loader) }
    }
}
