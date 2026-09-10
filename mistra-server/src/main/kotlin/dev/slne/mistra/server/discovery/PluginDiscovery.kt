package dev.slne.mistra.server.discovery

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.server.classloader.MistraPluginClassLoader
import dev.slne.mistra.server.descriptor.DescriptorLoader
import dev.slne.mistra.server.descriptor.InvalidDescriptorException
import dev.slne.mistra.server.library.PluginLoaderRunner
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.io.path.createDirectories
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Scans the plugins directory one level deep and builds a provider per jar.
 *
 * Order is SORTED FILENAME, not filesystem enumeration order — `provides`
 * first-wins would otherwise be platform-dependent. ADR-0007.
 *
 * ADR-0007 "Duplicates and aliases": a duplicate plugin `name` is an error and
 * the later jar is dropped entirely; an ambiguous `provides` alias is a warning
 * and only the later claim on that alias is ignored (the plugin itself is kept).
 * Discovery is the one place that sees every plugin exactly once, which is why
 * both diagnostics live here rather than in the graphs that consume this list.
 */
class PluginDiscovery(
    private val pluginsDirectory: Path,
    private val dataRoot: Path,
    private val parent: ClassLoader,
) {

    private val logger = LoggerFactory.getLogger(PluginDiscovery::class.java)

    fun discover(): List<PluginProvider> {
        pluginsDirectory.createDirectories()

        val jars = pluginsDirectory.listDirectoryEntries()
            .filter { it.isRegularFile() && it.extension.equals("jar", ignoreCase = true) }
            .sortedBy { it.name }

        // name -> filename of the jar that first claimed it (duplicate-name detection).
        val acceptedNames = mutableMapOf<String, String>()
        // provides alias -> plugin name of its first claimant (ambiguous-alias detection).
        val aliasClaimants = mutableMapOf<String, String>()

        val providers = mutableListOf<PluginProvider>()

        for (path in jars) {
            try {
                val meta = JarFile(path.toFile()).use { DescriptorLoader.load(it, path) }

                // Detected right after the descriptor is parsed and before any heavyweight
                // construction (loader run, classloader open), so a dropped duplicate never
                // leaks an open jar handle — which on Windows would lock the file.
                val firstOwner = acceptedNames[meta.name]
                if (firstOwner != null) {
                    logger.error(
                        "Duplicate plugin name '{}': dropping '{}' because '{}' already claimed it",
                        meta.name, path.name, firstOwner,
                    )
                    continue
                }

                val provider = buildProvider(meta, path)
                acceptedNames[meta.name] = path.name
                recordAliasClaims(meta, aliasClaimants)
                providers += provider
            } catch (e: InvalidDescriptorException) {
                logger.error("Could not load '{}': {}", path.name, e.message)
            } catch (e: Exception) {
                logger.error("Could not load '{}'", path.name, e)
            }
        }

        return providers
    }

    /** First-wins, matching the `putIfAbsent` resolution `DependencyGraph`/`LoadOrderGraph` use. */
    private fun recordAliasClaims(meta: PluginMeta, aliasClaimants: MutableMap<String, String>) {
        for (alias in meta.provides) {
            val firstClaimant = aliasClaimants.putIfAbsent(alias, meta.name)
            if (firstClaimant != null && firstClaimant != meta.name) {
                logger.warn(
                    "Ambiguous provides alias '{}': already claimed by '{}', ignoring the claim from '{}'",
                    alias, firstClaimant, meta.name,
                )
            }
        }
    }

    private fun buildProvider(meta: PluginMeta, path: Path): PluginProvider {
        val dataDirectory = dataRoot.resolve(meta.name).createDirectories()

        // ADR-0005: the `loader:` class runs on a throwaway classloader, before the
        // real one exists, so its static state cannot leak into the plugin.
        val libraryLoader = PluginLoaderRunner.run(meta, path, dataDirectory, parent)

        val classLoader = try {
            MistraPluginClassLoader(meta, path, parent, libraryLoader)
        } catch (e: Exception) {
            // If construction fails (e.g. an unreadable/truncated jar), the library loader
            // it would otherwise have owned and closed alongside itself is orphaned — nothing
            // else holds a reference to it, and discover()'s per-jar catch just logs and moves
            // on, so an unclosed library loader would keep its artifact jars open for the
            // life of the server. Close it defensively and let the original exception
            // propagate to that per-jar catch.
            try {
                libraryLoader?.close()
            } catch (closeFailure: Exception) {
                logger.debug("Failed to close orphaned library loader for '{}'", meta.name, closeFailure)
            }
            throw e
        }
        logger.info("Discovered {} v{}", meta.name, meta.version)
        return PluginProvider(meta, path, classLoader, dataDirectory)
    }
}
