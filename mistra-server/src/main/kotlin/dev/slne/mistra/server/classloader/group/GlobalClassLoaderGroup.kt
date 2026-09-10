package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader
import java.util.concurrent.CopyOnWriteArrayList

/** Everyone. Backs `has-open-classloader: true`. ADR-0004. */
class GlobalClassLoaderGroup(
    loaders: MutableList<ConfiguredPluginClassLoader> = CopyOnWriteArrayList(),
) : SimpleListClassLoaderGroup(loaders, ClassLoaderAccess.ALL) {
    val loaders: List<ConfiguredPluginClassLoader> get() = classloaders.toList()
}
