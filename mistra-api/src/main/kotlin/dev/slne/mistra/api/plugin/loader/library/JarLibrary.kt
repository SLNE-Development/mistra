package dev.slne.mistra.api.plugin.loader.library

import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryLoadingException
import dev.slne.mistra.api.plugin.loader.LibraryStore
import java.nio.file.Files
import java.nio.file.Path

/** A single jar already on disk. */
class JarLibrary(private val path: Path) : ClassPathLibrary {
    override fun register(store: LibraryStore) {
        if (!Files.exists(path)) throw LibraryLoadingException("library jar does not exist: $path")
        store.addLibrary(path)
    }
}
