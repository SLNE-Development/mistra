package dev.slne.mistra.server.library

import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryStore
import dev.slne.mistra.api.plugin.loader.MistraClasspathBuilder
import dev.slne.mistra.api.plugin.loader.MistraPluginLoader
import dev.slne.mistra.server.classloader.SimplePluginClassLoader
import org.slf4j.LoggerFactory
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path

class ClasspathBuilderImpl(
    override val meta: PluginMeta,
    override val dataDirectory: Path,
) : MistraClasspathBuilder {

    private val libraries = mutableListOf<ClassPathLibrary>()

    override fun addLibrary(library: ClassPathLibrary): MistraClasspathBuilder =
        apply { libraries += library }

    /**
     * One flat URLClassLoader per plugin, parented on the app loader — a SIBLING
     * of the plugin loader, never its parent. ADR-0004, ADR-0005.
     * Returns null when the plugin declared no libraries.
     */
    fun buildLibraryLoader(parent: ClassLoader): URLClassLoader? {
        if (libraries.isEmpty()) return null

        val paths = mutableListOf<Path>()
        val store = LibraryStore { paths.add(it) }
        libraries.forEach { it.register(store) }
        if (paths.isEmpty()) return null

        val urls: Array<URL> = paths.map { it.toUri().toURL() }.toTypedArray()
        return URLClassLoader("${meta.name}-libraries", urls, parent)
    }
}

/**
 * Runs a plugin's `loader:` class on a THROWAWAY classloader so its static state
 * cannot leak into the plugin's runtime. ADR-0005.
 */
object PluginLoaderRunner {

    private val logger = LoggerFactory.getLogger(PluginLoaderRunner::class.java)

    fun run(meta: PluginMeta, source: Path, dataDirectory: Path, parent: ClassLoader): URLClassLoader? {
        val loaderClass = meta.loaderClass ?: return null

        val builder = ClasspathBuilderImpl(meta, dataDirectory)
        SimplePluginClassLoader("${meta.name}-loader", source, parent).use { throwaway ->
            val instance = throwaway.loadClass(loaderClass)
                .getDeclaredConstructor()
                .apply { isAccessible = true }
                .newInstance() as MistraPluginLoader
            instance.classloader(builder)
        }

        logger.debug("Resolved libraries for {}", meta.name)
        return builder.buildLibraryLoader(parent)
    }
}
