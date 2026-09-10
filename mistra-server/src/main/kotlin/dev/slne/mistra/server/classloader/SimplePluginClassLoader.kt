package dev.slne.mistra.server.classloader

import dev.slne.mistra.server.descriptor.NamespaceChecker
import org.jetbrains.annotations.VisibleForTesting
import java.io.Closeable
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path
import java.security.CodeSource
import java.util.jar.JarFile

/**
 * A URLClassLoader over exactly one plugin jar. Reimplements the parts of
 * URLClassLoader.findClass we need control over: reserved-namespace rejection,
 * package definition from the manifest (so sealing works), and a CodeSource
 * carrying the jar's code signers so signed jars stay verifiable. ADR-0004.
 *
 * The JarFile is opened once and held for the loader's lifetime — plugins are
 * never unloaded (ADR-0011), so there is nothing to reopen for.
 */
open class SimplePluginClassLoader(
    name: String,
    protected val source: Path,
    parent: ClassLoader,
) : URLClassLoader(name, arrayOf(source.toUri().toURL()), parent), Closeable {

    protected val jar: JarFile = JarFile(source.toFile(), true, JarFile.OPEN_READ, JarFile.runtimeVersion())
    private val jarUrl: URL = source.toUri().toURL()
    private val manifest = jar.manifest

    override fun findClass(name: String): Class<*> {
        if (NamespaceChecker.isReservedForLoading(name)) {
            throw ClassNotFoundException("$name is in a namespace reserved by mistra")
        }

        val entry = jar.getJarEntry(name.replace('.', '/') + ".class")
            ?: throw ClassNotFoundException(name)

        val bytes = jar.getInputStream(entry).use { it.readAllBytes() }

        definePackageFor(name)

        val codeSource = CodeSource(jarUrl, entry.codeSigners)
        return defineClass(name, bytes, 0, bytes.size, codeSource)
    }

    private fun definePackageFor(className: String) {
        val packageName = className.substringBeforeLast('.', missingDelimiterValue = "")
        if (packageName.isEmpty() || getDefinedPackage(packageName) != null) return

        try {
            if (manifest != null) definePackage(packageName, manifest, jarUrl)
            else definePackage(packageName, null, null, null, null, null, null, null)
        } catch (_: IllegalArgumentException) {
            // Another thread defined it between our check and our call. Parallel-capable
            // loaders must tolerate this rather than fail the class load.
        }
    }

    override fun close() {
        try { super.close() } finally { jar.close() }
    }

    @VisibleForTesting
    fun findClassForTest(name: String): Class<*> = findClass(name)

    @VisibleForTesting
    fun definedPackageForTest(name: String): Package? = getDefinedPackage(name)

    companion object {
        init { registerAsParallelCapable() }
    }
}
