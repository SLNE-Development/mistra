package dev.slne.mistra.api.plugin.loader

import dev.slne.mistra.api.plugin.PluginMeta
import java.nio.file.Path

interface MistraClasspathBuilder {
    val meta: PluginMeta
    val dataDirectory: Path
    fun addLibrary(library: ClassPathLibrary): MistraClasspathBuilder
}
