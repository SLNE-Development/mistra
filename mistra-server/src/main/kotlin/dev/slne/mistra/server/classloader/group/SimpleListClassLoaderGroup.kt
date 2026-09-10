package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader

/**
 * Shared delegation loop. ADR-0004: every peer lookup passes checkGroup = false,
 * which caps group recursion at one hop and is the entire cycle-safety mechanism.
 */
open class SimpleListClassLoaderGroup(
    protected val classloaders: MutableList<ConfiguredPluginClassLoader>,
    override val access: ClassLoaderAccess,
) : PluginClassLoaderGroup {

    override fun getClassByName(
        name: String,
        resolve: Boolean,
        requester: ConfiguredPluginClassLoader,
    ): Class<*>? {
        for (loader in classloaders) {
            if (loader === requester) continue
            try {
                return loader.loadClass(name, resolve, false, true)
            } catch (_: ClassNotFoundException) {
                // try the next peer
            }
        }
        return null
    }

    override fun add(loader: ConfiguredPluginClassLoader) {
        if (loader !in classloaders) classloaders += loader
    }

    override fun remove(loader: ConfiguredPluginClassLoader) {
        classloaders -= loader
    }
}
