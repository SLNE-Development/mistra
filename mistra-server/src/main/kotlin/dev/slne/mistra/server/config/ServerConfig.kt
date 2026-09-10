package dev.slne.mistra.server.config

import dev.slne.mistra.api.plugin.ServerConfigView
import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Setting
import java.nio.file.Path

@ConfigSerializable
data class AuthConfig(
    @Setting("mode") val mode: String = "offline",
    @Setting("secret") val secret: String = "",
)

@ConfigSerializable
data class ServerConfig(
    @Setting("host") override val host: String = "0.0.0.0",
    @Setting("port") override val port: Int = 25565,
    @Setting("auth") val auth: AuthConfig = AuthConfig(),
    @Setting("plugins-directory") val pluginsDirectoryName: String = "plugins",
) : ServerConfigView {

    override val authMode: String get() = auth.mode
    override val pluginsDirectory: Path get() = Path.of(pluginsDirectoryName)

    companion object {
        val AUTH_MODES = setOf("offline", "online", "velocity", "bungee")
    }
}
