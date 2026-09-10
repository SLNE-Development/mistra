package dev.slne.mistra.gradle

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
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

            mistra {
                main = "com.acme.AcmePlugin"
            }
            """.trimIndent(),
            "generateMistraPluginDescription",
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
            plugins {
                java
                id("dev.slne.mistra.plugin-yml")
            }

            mistra {
                main = "com.acme.AcmePlugin"
                bootstrapDependencies {
                    register("Foo") { load = dev.slne.mistra.gradle.LoadOrder.BEFORE }
                }
                pluginDependencies {
                    register("Bar") {
                        load = dev.slne.mistra.gradle.LoadOrder.AFTER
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
