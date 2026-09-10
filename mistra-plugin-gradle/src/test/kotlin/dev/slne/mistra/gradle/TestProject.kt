package dev.slne.mistra.gradle

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/**
 * A throwaway single-project Gradle build with the plugin under test applied.
 *
 * `withPluginClasspath()` injects the plugin's own runtime classpath, which is why
 * the temp build needs no repository declaration to find Configurate.
 */
class TestProject(val dir: Path) {

    fun build(buildScript: String, vararg args: String): BuildResult =
        runner(buildScript, *args).build()

    fun buildAndFail(buildScript: String, vararg args: String): BuildResult =
        runner(buildScript, *args).buildAndFail()

    private fun runner(buildScript: String, vararg args: String): GradleRunner {
        dir.resolve("settings.gradle.kts").writeText("""rootProject.name = "test-plugin"""")
        dir.resolve("build.gradle.kts").writeText(buildScript)
        return GradleRunner.create()
            .withProjectDir(dir.toFile())
            .withPluginClasspath()
            .withArguments(*args, "--stacktrace")
            .forwardOutput()
    }

    /** Reads the generated descriptor, failing loudly if the task did not produce one. */
    fun descriptorText(): String {
        val file = dir.resolve("build/generated/mistra-plugin-yml/mistra-plugin.yml")
        check(Files.exists(file)) { "no descriptor generated at $file" }
        return Files.readString(file)
    }

    companion object {
        fun create(root: Path): TestProject = TestProject(root.also { it.createDirectories() })
    }
}
