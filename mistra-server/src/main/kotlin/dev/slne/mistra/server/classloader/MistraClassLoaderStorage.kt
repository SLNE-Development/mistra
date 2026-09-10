package dev.slne.mistra.server.classloader

import dev.slne.mistra.server.classloader.group.ClassLoaderAccess
import dev.slne.mistra.server.classloader.group.GlobalClassLoaderGroup
import dev.slne.mistra.server.classloader.group.LockingClassLoaderGroup
import dev.slne.mistra.server.classloader.group.PluginClassLoaderGroup
import dev.slne.mistra.server.classloader.group.StaticClassLoaderGroup
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.jetbrains.annotations.VisibleForTesting

/**
 * Owns every classloader group. An instance, not a global static, so tests can
 * build one per case. ADR-0004.
 */
class MistraClassLoaderStorage {

    private val globalGroup = GlobalClassLoaderGroup()
    private val groups = mutableListOf<PluginClassLoaderGroup>(globalGroup)

    /**
     * The group most recently issued to each loader by [registerAccessBackedGroup],
     * so a re-registration (Task 8's per-phase `refreshGroup`) can retire the old
     * one instead of leaking it into [groups] forever. Loaders never override
     * `equals`/`hashCode`, so identity semantics are what's wanted here.
     */
    private val issuedGroups = IdentityHashMap<ConfiguredPluginClassLoader, PluginClassLoaderGroup>()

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
        val visible = CopyOnWriteArrayList(globalGroup.loaders.filter { it !== loader && access.canAccess(it) })
        val group = LockingClassLoaderGroup(StaticClassLoaderGroup(visible, access, loader))

        issuedGroups.remove(loader)?.let { groups -= it }

        linkIntoExistingGroups(loader)
        globalGroup.add(loader)
        groups += group
        issuedGroups[loader] = group
        return group
    }

    @Synchronized
    fun unregister(loader: ConfiguredPluginClassLoader) {
        groups.forEach { it.remove(loader) }
        globalGroup.remove(loader)
        issuedGroups.remove(loader)?.let { groups -= it }
    }

    /** Make this loader visible to every already-registered group that accepts it. */
    private fun linkIntoExistingGroups(loader: ConfiguredPluginClassLoader) {
        groups.forEach { group -> if (group.access.canAccess(loader)) group.add(loader) }
    }

    /** Number of registered groups, including the global group. For tests only. */
    @VisibleForTesting
    @Synchronized
    fun groupCount(): Int = groups.size
}
