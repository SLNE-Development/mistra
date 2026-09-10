package dev.slne.mistra.server.classloader

import dev.slne.mistra.server.Fixtures
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class SimplePluginClassLoaderTest {

    private fun loader(fixture: String) =
        SimplePluginClassLoader(fixture, Fixtures.jar(fixture), javaClass.classLoader)

    @Test
    fun `loads a class from its own jar`() {
        loader("alpha").use { cl ->
            val type = cl.loadClass("fixture.alpha.AlphaApi")
            assertSame(cl, type.classLoader, "must be defined by this loader, not the parent")
            assertEquals("alpha", type.getMethod("greet").invoke(null))
        }
    }

    @Test
    fun `delegates to the parent for platform classes`() {
        loader("alpha").use { cl ->
            assertSame(String::class.java, cl.loadClass("java.lang.String"))
        }
    }

    @Test
    fun `throws for a class that is not in the jar`() {
        loader("alpha").use { cl ->
            assertThrows<ClassNotFoundException> { cl.loadClass("fixture.beta.BetaMain") }
        }
    }

    @Test
    fun `refuses to define a class in a reserved namespace`() {
        loader("alpha").use { cl ->
            assertThrows<ClassNotFoundException> { cl.findClassForTest("dev.slne.mistra.api.Fake") }
        }
    }

    @Test
    fun `defines the package so sealing information is available`() {
        loader("alpha").use { cl ->
            cl.loadClass("fixture.alpha.AlphaApi")
            assertNotNull(cl.definedPackageForTest("fixture.alpha"))
        }
    }

    @Test
    fun `exposes resources from its own jar`() {
        loader("alpha").use { cl ->
            assertNotNull(cl.getResource("mistra-plugin.yml"))
        }
    }
}
