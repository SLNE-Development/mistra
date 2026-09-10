package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader

fun interface ClassLoaderAccess {
    fun canAccess(loader: ConfiguredPluginClassLoader): Boolean

    companion object {
        val NONE = ClassLoaderAccess { false }
        val ALL = ClassLoaderAccess { true }
    }
}

interface PluginClassLoaderGroup {
    val access: ClassLoaderAccess
    fun getClassByName(name: String, resolve: Boolean, requester: ConfiguredPluginClassLoader): Class<*>?
    fun add(loader: ConfiguredPluginClassLoader)
    fun remove(loader: ConfiguredPluginClassLoader)
}
