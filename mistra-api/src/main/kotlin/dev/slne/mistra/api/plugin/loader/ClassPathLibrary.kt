package dev.slne.mistra.api.plugin.loader

import java.nio.file.Path

class LibraryLoadingException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Where a resolved artifact is handed to. */
fun interface LibraryStore {
    fun addLibrary(path: Path)
}

/**
 * A declaration of libraries. Resolution is deferred until [register] is called,
 * so declaring is cheap and IO happens once, at classpath-build time. ADR-0005.
 */
fun interface ClassPathLibrary {
    fun register(store: LibraryStore)
}
