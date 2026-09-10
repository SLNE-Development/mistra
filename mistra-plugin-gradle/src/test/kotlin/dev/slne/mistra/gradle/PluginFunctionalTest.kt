package dev.slne.mistra.gradle

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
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
}
