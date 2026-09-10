package dev.slne.mistra.server.config

import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.nio.file.Path
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists

/**
 * defaults < server.yml < env < system properties < CLI. Most explicit wins.
 * ADR-0012.
 */
object ConfigResolver {

    fun resolve(
        configFile: Path,
        env: Map<String, String> = System.getenv(),
        sysProps: Map<String, String> = System.getProperties()
            .entries.associate { it.key.toString() to it.value.toString() },
        cliArgs: Array<String> = emptyArray(),
    ): ServerConfig {
        val fromFile = loadOrCreate(configFile)
        val cli = parseCli(cliArgs)

        fun pick(vararg candidates: String?): String? = candidates.firstNotNullOfOrNull { it }

        // Highest precedence first.
        val host = pick(cli["host"], sysProps["mistra.host"], env["MISTRA_HOST"]) ?: fromFile.host
        val port = pick(cli["port"], sysProps["mistra.port"], env["MISTRA_PORT"])
            ?.toIntOrNull() ?: fromFile.port
        val mode = pick(cli["auth"], sysProps["mistra.auth.mode"], env["MISTRA_AUTH_MODE"])
            ?: fromFile.auth.mode
        val secret = pick(cli["auth-secret"], sysProps["mistra.auth.secret"], env["MISTRA_AUTH_SECRET"])
            ?: fromFile.auth.secret
        val pluginsDir = pick(cli["plugins"], sysProps["mistra.plugins"], env["MISTRA_PLUGINS"])
            ?: fromFile.pluginsDirectoryName

        require(mode.lowercase() in ServerConfig.AUTH_MODES) {
            "unknown auth mode '$mode'; expected one of ${ServerConfig.AUTH_MODES.sorted()}"
        }
        require(mode.lowercase() != "velocity" || secret.isNotBlank()) {
            "auth mode 'velocity' requires a forwarding secret " +
                "(server.yml auth.secret, MISTRA_AUTH_SECRET, or --auth-secret)"
        }

        return ServerConfig(host, port, AuthConfig(mode.lowercase(), secret), pluginsDir)
    }

    private fun loadOrCreate(configFile: Path): ServerConfig {
        val loader = YamlConfigurationLoader.builder()
            .path(configFile)
            .nodeStyle(NodeStyle.BLOCK)
            .indent(2)
            .defaultOptions { options ->
                options.serializers { it.registerAnnotatedObjects(objectMapperFactory()) }
                    .header(
                        "mistra server configuration.\n" +
                            "Every value can be overridden, lowest to highest precedence:\n" +
                            "  this file  <  MISTRA_* env vars  <  -Dmistra.* system properties  <  CLI args\n" +
                            "auth.mode: offline | online | velocity | bungee"
                    )
            }
            .build()

        if (!configFile.exists()) configFile.createParentDirectories()

        val node = loader.load()
        val config = node.get(ServerConfig::class.java) ?: ServerConfig()
        // Write back so a fresh install gets a documented file, and so new keys appear.
        node.set(ServerConfig::class.java, config)
        loader.save(node)
        return config
    }

    /** Supports `--key value` and `--key=value`. */
    private fun parseCli(args: Array<String>): Map<String, String> = buildMap {
        var i = 0
        while (i < args.size) {
            val arg = args[i]
            if (arg.startsWith("--")) {
                val body = arg.removePrefix("--")
                if ("=" in body) {
                    put(body.substringBefore('='), body.substringAfter('='))
                } else if (i + 1 < args.size && !args[i + 1].startsWith("--")) {
                    put(body, args[i + 1]); i++
                }
            }
            i++
        }
    }
}
