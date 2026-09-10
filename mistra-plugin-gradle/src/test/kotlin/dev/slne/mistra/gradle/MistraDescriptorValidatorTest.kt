package dev.slne.mistra.gradle

import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MistraDescriptorValidatorTest {

    private fun model(
        name: String = "Acme",
        version: String = "1.0.0",
        main: String = "com.acme.AcmePlugin",
        bootstrapper: String? = null,
        loader: String? = null,
        provides: List<String> = emptyList(),
        bootstrapDependencies: List<DependencyModel> = emptyList(),
        pluginDependencies: List<DependencyModel> = emptyList(),
    ) = DescriptorModel(
        name = name,
        version = version,
        main = main,
        bootstrapper = bootstrapper,
        loader = loader,
        provides = provides,
        hasOpenClassloader = false,
        description = null,
        authors = emptyList(),
        contributors = emptyList(),
        website = null,
        prefix = null,
        bootstrapDependencies = bootstrapDependencies,
        pluginDependencies = pluginDependencies,
    )

    private fun dependency(name: String) =
        DependencyModel(name, LoadOrder.OMIT, required = true, joinClasspath = true)

    @Test
    fun `accepts a minimal valid descriptor`() {
        MistraDescriptorValidator.validate(model())
    }

    @Test
    fun `rejects a blank name`() {
        val error = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(name = ""))
        }
        assertTrue(error.message!!.contains("'name' is required"), error.message!!)
    }

    @Test
    fun `rejects a blank version`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(version = ""))
        }
    }

    @Test
    fun `rejects Gradle's unspecified version and says how to fix it`() {
        // `project.version` defaults to the literal string "unspecified", which is
        // non-blank and so passes every other rule. Gradle-side only, on purpose:
        // see MistraDescriptorValidator and DescriptorParityTest.
        listOf("unspecified", "Unspecified", "UNSPECIFIED").forEach { version ->
            val error = assertFailsWith<InvalidPluginDescriptionException>(
                "expected version '$version' to be rejected",
            ) {
                MistraDescriptorValidator.validate(model(version = version))
            }
            assertTrue(
                error.message!!.contains("unspecified", ignoreCase = true),
                error.message!!,
            )
            assertTrue(error.message!!.contains("mistra { }"), error.message!!)
        }
    }

    @Test
    fun `accepts a version that merely contains the word unspecified`() {
        MistraDescriptorValidator.validate(model(version = "1.0.0-unspecified"))
    }

    @Test
    fun `rejects a blank main`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(main = ""))
        }
    }

    @Test
    fun `rejects the reserved names, case-insensitively`() {
        listOf("mistra", "Mistra", "MISTRA", "minestom", "Minestom").forEach { reserved ->
            val error = assertFailsWith<InvalidPluginDescriptionException>(
                "expected $reserved to be rejected",
            ) {
                MistraDescriptorValidator.validate(model(name = reserved))
            }
            assertTrue(error.message!!.contains("reserved"), error.message!!)
        }
    }

    @Test
    fun `rejects a name with a space`() {
        val error = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(name = "My Plugin"))
        }
        assertTrue(error.message!!.contains("no spaces"), error.message!!)
    }

    @Test
    fun `accepts the full legal name character set`() {
        MistraDescriptorValidator.validate(model(name = "My_Plugin.v2-beta"))
    }

    @Test
    fun `rejects a main class in a reserved namespace`() {
        listOf("dev.slne.mistra.Sneaky", "net.minestom.Sneaky").forEach { className ->
            val error = assertFailsWith<InvalidPluginDescriptionException>(
                "expected $className to be rejected",
            ) {
                MistraDescriptorValidator.validate(model(main = className))
            }
            assertTrue(error.message!!.contains("reserved namespace"), error.message!!)
        }
    }

    @Test
    fun `rejects a bootstrapper or loader in a reserved namespace`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(bootstrapper = "dev.slne.mistra.Boot"))
        }
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(loader = "net.minestom.Loader"))
        }
    }

    @Test
    fun `rejects a reserved provides alias`() {
        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(provides = listOf("mistra")))
        }
    }

    @Test
    fun `rejects a self-dependency in either section`() {
        val fromBootstrap = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(
                model(bootstrapDependencies = listOf(dependency("Acme"))),
            )
        }
        assertTrue(fromBootstrap.message!!.contains("dependency on itself"), fromBootstrap.message!!)

        assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(
                model(pluginDependencies = listOf(dependency("Acme"))),
            )
        }
    }

    @Test
    fun `rejects a self-provides alias`() {
        val error = assertFailsWith<InvalidPluginDescriptionException> {
            MistraDescriptorValidator.validate(model(provides = listOf("Acme")))
        }
        assertTrue(error.message!!.contains("alias for itself"), error.message!!)
    }
}
