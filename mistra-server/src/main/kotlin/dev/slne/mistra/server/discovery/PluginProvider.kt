package dev.slne.mistra.server.discovery

import dev.slne.mistra.api.plugin.MistraBootstrap
import dev.slne.mistra.api.plugin.MistraPlugin
import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.MistraPluginClassLoader
import dev.slne.mistra.server.event.PluginEventRegistryImpl
import kotlinx.coroutines.CompletableJob
import java.nio.file.Path

enum class PluginState { DISCOVERED, BOOTSTRAPPED, CONSTRUCTED, INITIALISED, STARTED, STOPPED, DISABLED }

/** Everything mistra knows about one discovered plugin, as it advances through the phases. */
class PluginProvider(
    val meta: PluginMeta,
    val source: Path,
    /** Nullable so the phase engine and teardown can be tested without real jars. */
    val classLoader: MistraPluginClassLoader?,
    val dataDirectory: Path,
) {
    var state: PluginState = PluginState.DISCOVERED
    var bootstrap: MistraBootstrap? = null
    var plugin: MistraPlugin? = null
    var events: PluginEventRegistryImpl? = null
    var job: CompletableJob? = null

    /** True once a start-side hook has been entered — gates whether onStop runs. ADR-0008. */
    var enteredStartHook: Boolean = false

    override fun toString() = "${meta.name} v${meta.version} [$state]"
}
