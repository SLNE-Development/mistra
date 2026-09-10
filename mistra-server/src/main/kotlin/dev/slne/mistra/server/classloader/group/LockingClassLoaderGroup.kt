package dev.slne.mistra.server.classloader.group

import com.google.common.util.concurrent.Striped
import dev.slne.mistra.server.classloader.ConfiguredPluginClassLoader
import kotlin.concurrent.withLock

/**
 * Thread-safety decorator: a fixed stripe pool keyed by class name, so lookups
 * for different names usually proceed in parallel while lookups for the same
 * name are serialised. With striping, two unrelated names can share a stripe
 * (and therefore briefly contend) — that is an accepted trade-off, not a bug.
 */
@Suppress("UnstableApiUsage")
class LockingClassLoaderGroup(private val delegate: PluginClassLoaderGroup) : PluginClassLoaderGroup {

    private val locks = Striped.lock(64)

    override val access: ClassLoaderAccess get() = delegate.access

    override fun getClassByName(
        name: String,
        resolve: Boolean,
        requester: ConfiguredPluginClassLoader,
    ): Class<*>? {
        return locks.get(name).withLock { delegate.getClassByName(name, resolve, requester) }
    }

    override fun add(loader: ConfiguredPluginClassLoader) = delegate.add(loader)
    override fun remove(loader: ConfiguredPluginClassLoader) = delegate.remove(loader)
}
