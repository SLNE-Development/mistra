package dev.slne.mistra.api.plugin

import dev.slne.mistra.api.event.PluginEventRegistry
import kotlinx.coroutines.CoroutineScope
import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import org.jetbrains.annotations.ApiStatus
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/**
 * Base class for a mistra plugin. Declared as `main:` in mistra-plugin.yml.
 *
 * Three hooks, all optional, all suspend (ADR-0006):
 *   onInit  - after MinecraftServer.init(); the registration window
 *   onStart - after server.start(); every plugin's onInit has completed
 *   onStop  - before MinecraftServer.stopCleanly(); the server is still alive
 *
 * The plugin IS a CoroutineScope (ADR-0009): `launch { }` runs on the tick.
 * Its job is a child of a server-wide root job, so shutdown always cancels it.
 *
 * Do NOT touch meta/logger/events/launch from your constructor — the context is
 * injected immediately after construction, and doing so throws with a message
 * saying exactly this.
 */
abstract class MistraPlugin : CoroutineScope {

    private var pluginContext: PluginContext? = null

    private val context: PluginContext
        get() = checkNotNull(pluginContext) {
            "plugin context is not available yet — do not use plugin APIs from the constructor; " +
                "move the work into onInit()"
        }

    val meta: PluginMeta get() = context.meta

    /** `plugins/<name>/`, created before onInit. ADR-0013. */
    val dataDirectory: Path get() = context.dataDirectory

    val logger: ComponentLogger get() = context.logger

    val events: PluginEventRegistry get() = context.events

    final override val coroutineContext: CoroutineContext get() = context.coroutineContext

    open suspend fun onInit() {}
    open suspend fun onStart() {}
    open suspend fun onStop() {}

    @ApiStatus.Internal
    fun initContext(context: PluginContext) {
        check(pluginContext == null) { "plugin context already initialised for ${context.meta.name}" }
        pluginContext = context
    }
}
