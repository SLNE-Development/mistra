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

    /**
     * True once onInit has RETURNED successfully — gates whether onStop runs. ADR-0008's
     * teardown table: a plugin disabled during onInit "never entered a start hook", so
     * authors may assume onStop implies a prior successful onInit.
     */
    var enteredStartHook: Boolean = false

    /**
     * True once onStop has been invoked, from wherever. Shutdown runs it as a phase (in
     * reverse dependency order, accumulating failures) and teardown runs it best-effort
     * for a plugin disabled at runtime; a normal plugin must still get exactly one.
     */
    var stopHookInvoked: Boolean = false

    override fun toString() = "${meta.name} v${meta.version} [$state]"
}
