package dev.slne.mistra.api.plugin

import java.nio.file.Path

/** Read-only view of the resolved server config. ADR-0012. */
interface ServerConfigView {
    val host: String
    val port: Int
    /** one of: offline, online, velocity, bungee */
    val authMode: String
    val pluginsDirectory: Path
}
