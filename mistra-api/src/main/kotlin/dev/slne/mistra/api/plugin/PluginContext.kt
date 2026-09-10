package dev.slne.mistra.api.plugin

import dev.slne.mistra.api.event.PluginEventRegistry
import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import org.jetbrains.annotations.ApiStatus
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/** Everything the server injects into a [MistraPlugin] before its first hook. */
@ApiStatus.Internal
interface PluginContext {
    val meta: PluginMeta
    val dataDirectory: Path
    val logger: ComponentLogger
    val events: PluginEventRegistry
    val coroutineContext: CoroutineContext
}
