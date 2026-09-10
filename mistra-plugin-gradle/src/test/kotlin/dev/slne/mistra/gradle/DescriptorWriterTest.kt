package dev.slne.mistra.gradle

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DescriptorWriterTest {

    private fun model(
        name: String = "Acme",
        version: String = "1.0.0",
        provides: List<String> = emptyList(),
        hasOpenClassloader: Boolean = false,
        bootstrapDependencies: List<DependencyModel> = emptyList(),
        pluginDependencies: List<DependencyModel> = emptyList(),
    ) = DescriptorModel(
        name = name,
        version = version,
        main = "com.acme.AcmePlugin",
        bootstrapper = null,
        loader = null,
        provides = provides,
        hasOpenClassloader = hasOpenClassloader,
        description = null,
        authors = emptyList(),
        contributors = emptyList(),
        website = null,
        prefix = null,
        bootstrapDependencies = bootstrapDependencies,
        pluginDependencies = pluginDependencies,
    )

    private fun write(model: DescriptorModel, tmp: Path): String {
        val target = tmp.resolve("mistra-plugin.yml")
        DescriptorWriter.write(model, target)
        return Files.readString(target)
    }

    @Test
    fun `writes the three required keys`(@TempDir tmp: Path) {
        val yaml = write(model(), tmp)

        assertTrue(yaml.contains("name: Acme"), yaml)
        assertTrue(yaml.contains("version: 1.0.0"), yaml)
        assertTrue(yaml.contains("main: com.acme.AcmePlugin"), yaml)
    }

    @Test
    fun `omits absent optional keys entirely`(@TempDir tmp: Path) {
        val yaml = write(model(), tmp)

        assertFalse(yaml.contains("bootstrapper"), yaml)
        assertFalse(yaml.contains("loader"), yaml)
        assertFalse(yaml.contains("website"), yaml)
        assertFalse(yaml.contains("provides"), yaml)
        assertFalse(yaml.contains("dependencies"), yaml)
        // false is the default, so writing it would be noise
        assertFalse(yaml.contains("has-open-classloader"), yaml)
    }

    @Test
    fun `uses kebab-case for has-open-classloader`(@TempDir tmp: Path) {
        val yaml = write(model(hasOpenClassloader = true), tmp)

        assertTrue(yaml.contains("has-open-classloader: true"), yaml)
    }

    @Test
    fun `writes load lowercase and always writes required and join-classpath`(@TempDir tmp: Path) {
        val yaml = write(
            model(
                pluginDependencies = listOf(
                    DependencyModel("Bar", LoadOrder.AFTER, required = false, joinClasspath = true),
                ),
            ),
            tmp,
        )

        assertTrue(yaml.contains("load: after"), yaml)
        assertTrue(yaml.contains("required: false"), yaml)
        assertTrue(yaml.contains("join-classpath: true"), yaml)
    }

    @Test
    fun `omits load when the order is OMIT but still writes the dependency`(@TempDir tmp: Path) {
        val yaml = write(
            model(
                bootstrapDependencies = listOf(
                    DependencyModel("Foo", LoadOrder.OMIT, required = true, joinClasspath = true),
                ),
            ),
            tmp,
        )

        assertTrue(yaml.contains("Foo"), yaml)
        assertFalse(yaml.contains("load:"), yaml)
        // Always emitted so the mapping is never empty - see ADR-0016 consequences.
        assertTrue(yaml.contains("required: true"), yaml)
        assertTrue(yaml.contains("join-classpath: true"), yaml)
    }

    @Test
    fun `separates the two dependency sections`(@TempDir tmp: Path) {
        val yaml = write(
            model(
                bootstrapDependencies = listOf(
                    DependencyModel("Foo", LoadOrder.BEFORE, required = true, joinClasspath = true),
                ),
                pluginDependencies = listOf(
                    DependencyModel("Bar", LoadOrder.AFTER, required = true, joinClasspath = true),
                ),
            ),
            tmp,
        )

        val bootstrapAt = yaml.indexOf("bootstrap:")
        val pluginAt = yaml.indexOf("plugin:")
        assertTrue(bootstrapAt >= 0, yaml)
        assertTrue(pluginAt > bootstrapAt, yaml)
        assertTrue(yaml.indexOf("Foo") in bootstrapAt..pluginAt, yaml)
        assertTrue(yaml.indexOf("Bar") > pluginAt, yaml)
        // ADR-0003 renamed Paper's `server` section to `plugin`.
        assertFalse(yaml.contains("server:"), yaml)
    }

    @Test
    fun `writes list-valued keys`(@TempDir tmp: Path) {
        val yaml = write(model(provides = listOf("Legacy", "Old")), tmp)

        assertTrue(yaml.contains("Legacy"), yaml)
        assertTrue(yaml.contains("Old"), yaml)
    }

    @Test
    fun `creates the parent directory if it is missing`(@TempDir tmp: Path) {
        val target = tmp.resolve("nested/deeper/mistra-plugin.yml")

        DescriptorWriter.write(model(), target)

        assertTrue(Files.exists(target), "expected $target to exist")
    }
}
