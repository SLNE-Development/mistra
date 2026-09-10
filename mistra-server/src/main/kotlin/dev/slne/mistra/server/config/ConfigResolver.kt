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
        val port = resolvePort(cli, sysProps, env) ?: fromFile.port
        val mode = pick(cli["auth"], sysProps["mistra.auth.mode"], env["MISTRA_AUTH_MODE"])
            ?: fromFile.auth.mode
        val secret = pick(cli["auth-secret"], sysProps["mistra.auth.secret"], env["MISTRA_AUTH_SECRET"])
            ?: fromFile.auth.secret
        val pluginsDir = pick(cli["plugins"], sysProps["mistra.plugins"], env["MISTRA_PLUGINS"])
            ?: fromFile.pluginsDirectoryName

        require(port in 1..65535) { "invalid port '$port'; expected 1..65535" }
        require(mode.lowercase() in ServerConfig.AUTH_MODES) {
            "unknown auth mode '$mode'; expected one of ${ServerConfig.AUTH_MODES.sorted()}"
        }
        require(mode.lowercase() != "velocity" || secret.isNotBlank()) {
            "auth mode 'velocity' requires a forwarding secret " +
                "(server.yml auth.secret, MISTRA_AUTH_SECRET, or --auth-secret)"
        }

        return ServerConfig(host, port, AuthConfig(mode.lowercase(), secret), pluginsDir)
    }

    /**
     * Resolves the port override in precedence order, throwing loudly if the highest-precedence
     * source that supplies a value does not parse as an integer, rather than silently falling
     * through to a lower-precedence value. Returns null only when no override is present at all,
     * letting the caller fall back to the file's value.
     */
    private fun resolvePort(
        cli: Map<String, String>,
        sysProps: Map<String, String>,
        env: Map<String, String>,
    ): Int? {
        cli["port"]?.let {
            return it.toIntOrNull() ?: throw IllegalArgumentException("invalid port '$it' from --port")
        }
        sysProps["mistra.port"]?.let {
            return it.toIntOrNull()
                ?: throw IllegalArgumentException("invalid port '$it' from -Dmistra.port")
        }
        env["MISTRA_PORT"]?.let {
            return it.toIntOrNull()
                ?: throw IllegalArgumentException("invalid port '$it' from MISTRA_PORT")
        }
        return null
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

        val fileExisted = configFile.exists()
        if (!fileExisted) configFile.createParentDirectories()

        val node = loader.load()
        val config = node.get(ServerConfig::class.java) ?: ServerConfig()

        // Only generate the file on first run. Re-serialising an existing file on every start
        // risks clobbering comments an operator hand-added, and ADR-0012 only requires the
        // commented file to be generated "on first run" — an absent key on an older file still
        // falls back to its default when read, so an upgrade keeps working without a rewrite.
        if (!fileExisted) {
            node.set(ServerConfig::class.java, config)
            loader.save(node)
        }
        return config
    }

    /**
     * Supports `--key value` and `--key=value`.
     *
     * Known limitation: the space-separated `--key value` form cannot take a value that itself
     * begins with `--` (it is read as the next flag). Use `--key=value` for such values, e.g. a
     * generated `--auth-secret`.
     */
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
