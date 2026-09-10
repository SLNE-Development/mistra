package dev.slne.mistra.server.library

import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryLoadingException
import dev.slne.mistra.api.plugin.loader.library.JarLibrary
import dev.slne.mistra.server.Fixtures
import dev.slne.mistra.server.graph.TestMeta
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ClasspathBuilderTest {

    @Test
    fun `no libraries means no library loader`(@TempDir dir: Path) {
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        assertNull(builder.buildLibraryLoader(javaClass.classLoader))
    }

    @Test
    fun `a jar library becomes loadable`(@TempDir dir: Path) {
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        builder.addLibrary(JarLibrary(Fixtures.jar("alpha")))

        val loader = assertNotNull(builder.buildLibraryLoader(javaClass.classLoader))
        loader.use {
            assertEquals("alpha", it.loadClass("fixture.alpha.AlphaApi").getMethod("greet").invoke(null))
        }
    }

    @Test
    fun `registration is deferred until the loader is built`(@TempDir dir: Path) {
        var registered = false
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        builder.addLibrary(ClassPathLibrary { registered = true })

        assertEquals(false, registered, "declaring must not do IO")
        builder.buildLibraryLoader(javaClass.classLoader)
        assertEquals(true, registered)
    }

    @Test
    fun `a missing jar fails loudly`(@TempDir dir: Path) {
        val builder = ClasspathBuilderImpl(TestMeta("Alpha"), dir)
        builder.addLibrary(JarLibrary(dir.resolve("nope.jar")))
        assertThrows<LibraryLoadingException> { builder.buildLibraryLoader(javaClass.classLoader) }
    }
}
