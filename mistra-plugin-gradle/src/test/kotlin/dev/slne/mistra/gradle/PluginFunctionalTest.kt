package dev.slne.mistra.gradle

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PluginFunctionalTest {

    @Test
    fun `registers the generate task`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        val result = project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "1.0.0"

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
            // The one invocation that also proves configuration-cache compatibility.
            // Keep it on the simplest case: if this ever fails, the cause is the
            // plugin's configuration, not this fixture.
            "--configuration-cache",
        )

        assertEquals(
            TaskOutcome.SUCCESS,
            result.task(":generateMistraPluginDescription")?.outcome,
        )
        assertTrue(project.descriptorText().contains("main: com.acme.AcmePlugin"))
    }

    @Test
    fun `defaults name and version from the Gradle project`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "2.5.0"

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        val yaml = project.descriptorText()
        // rootProject.name is set to "test-plugin" by the fixture.
        assertTrue(yaml.contains("name: test-plugin"), yaml)
        assertTrue(yaml.contains("version: 2.5.0"), yaml)
    }

    @Test
    fun `explicit values win over project defaults`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "2.5.0"

            mistra {
                name = "Acme"
                version = "9.9.9"
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        val yaml = project.descriptorText()
        assertTrue(yaml.contains("name: Acme"), yaml)
        assertTrue(yaml.contains("version: 9.9.9"), yaml)
    }

    @Test
    fun `declares dependencies in both sections`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            import dev.slne.mistra.gradle.LoadOrder

            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "1.0.0"

            mistra {
                main = "com.acme.AcmePlugin"
                bootstrapDependencies {
                    register("Foo") { load = LoadOrder.BEFORE }
                }
                pluginDependencies {
                    register("Bar") {
                        load = LoadOrder.AFTER
                        required = false
                        joinClasspath = false
                    }
                }
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        val yaml = project.descriptorText()
        assertTrue(yaml.contains("load: before"), yaml)
        assertTrue(yaml.contains("load: after"), yaml)
        assertTrue(yaml.contains("required: false"), yaml)
        assertTrue(yaml.contains("join-classpath: false"), yaml)
    }

    @Test
    fun `packages the descriptor into the jar`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "1.0.0"

            mistra {
                name = "Acme"
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "jar",
        )

        val jar = tmp.resolve("build/libs/test-plugin-1.0.0.jar")
        assertTrue(Files.exists(jar), "expected a jar at $jar")

        ZipFile(jar.toFile()).use { zip ->
            val entry = zip.getEntry("mistra-plugin.yml")
            assertNotNull(entry, "mistra-plugin.yml is not at the jar root")
            val text = zip.getInputStream(entry).bufferedReader().readText()
            assertTrue(text.contains("main: com.acme.AcmePlugin"), text)
        }
    }

    @Test
    fun `fails the build on a reserved plugin name`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        val result = project.buildAndFail(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra {
                name = "mistra"
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertTrue(
            result.output.contains("plugin name 'mistra' is reserved"),
            result.output,
        )
    }

    @Test
    fun `fails clearly when a hand-written descriptor is left behind`(@TempDir tmp: Path) {
        // The migration case: an author who applies this plugin without deleting
        // their old descriptor. Without this check they get processResources'
        // duplicate-entry failure, which names neither this plugin nor the file.
        val project = TestProject.create(tmp)
        val handWritten = tmp.resolve("src/main/resources/mistra-plugin.yml")
        handWritten.parent.createDirectories()
        handWritten.writeText(
            """
            name: Acme
            version: 1.0.0
            main: com.acme.AcmePlugin
            """.trimIndent(),
        )

        val result = project.buildAndFail(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertTrue(
            result.output.contains("a hand-written mistra-plugin.yml exists at"),
            result.output,
        )
        assertTrue(result.output.contains("dev.slne.mistra.plugin-yml"), result.output)
        assertTrue(result.output.contains(handWritten.toString()), result.output)
    }

    @Test
    fun `builds normally when the only descriptor is the generated one`(@TempDir tmp: Path) {
        // The guard must not fire on a project that has a `src/main/resources`
        // directory holding anything other than a descriptor.
        val project = TestProject.create(tmp)
        val other = tmp.resolve("src/main/resources/config.yml")
        other.parent.createDirectories()
        other.writeText("hello: world")

        project.build(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            version = "1.0.0"

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertTrue(project.descriptorText().contains("main: com.acme.AcmePlugin"))
    }

    @Test
    fun `fails the build when main is missing`(@TempDir tmp: Path) {
        val project = TestProject.create(tmp)

        val result = project.buildAndFail(
            """
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra { }
            """.trimIndent(),
            "generateMistraPluginDescription",
        )

        assertTrue(result.output.contains("'main' is required"), result.output)
    }
}
