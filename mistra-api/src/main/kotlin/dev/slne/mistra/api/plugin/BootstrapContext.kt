package dev.slne.mistra.api.plugin

import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import java.nio.file.Path

/**
 * What a bootstrapper is handed. Runs BEFORE MinecraftServer.init(), so no
 * Minestom manager exists yet — MinecraftServer.getX() will fail. ADR-0006.
 *
 * Setting system properties here is legal and is the point: Minestom's
 * ServerFlag fields are `static final`, read at class-init, so this is the only
 * window in which they take effect.
 */
interface BootstrapContext {
    val meta: PluginMeta
    val dataDirectory: Path
    val logger: ComponentLogger
    val serverConfig: ServerConfigView
}
