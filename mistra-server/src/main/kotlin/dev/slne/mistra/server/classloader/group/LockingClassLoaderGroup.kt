package dev.slne.mistra.server.classloader.group

import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Thread-safety decorator: one lock per class name, so lookups do not serialise globally. */
class LockingClassLoaderGroup(private val delegate: PluginClassLoaderGroup) : PluginClassLoaderGroup {

    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    override val access: ClassLoaderAccess get() = delegate.access

    override fun getClassByName(
        name: String,
        resolve: Boolean,
        requester: ConfiguredPluginClassLoader,
    ): Class<*>? {
        val lock = locks.computeIfAbsent(name) { ReentrantLock() }
        return try {
            lock.withLock { delegate.getClassByName(name, resolve, requester) }
        } finally {
            locks.remove(name, lock)
        }
    }

    override fun add(loader: ConfiguredPluginClassLoader) = delegate.add(loader)
    override fun remove(loader: ConfiguredPluginClassLoader) = delegate.remove(loader)
}
