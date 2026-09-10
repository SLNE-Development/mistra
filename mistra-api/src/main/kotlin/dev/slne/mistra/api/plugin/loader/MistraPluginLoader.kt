package dev.slne.mistra.api.plugin.loader

/**
 * Declared as `loader:` in mistra-plugin.yml. ADR-0005.
 *
 * IMPORTANT: your loader class is instantiated on a THROWAWAY classloader, not
 * your plugin's. Static state you set here does not reach your plugin.
 */
fun interface MistraPluginLoader {
    fun classloader(builder: MistraClasspathBuilder)
}
