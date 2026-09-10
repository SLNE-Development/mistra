package dev.slne.mistra.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType

/**
 * Generates `mistra-plugin.yml` from the Gradle build. ADR-0016.
 *
 * The descriptor schema is ADR-0003's. This plugin deliberately does NOT
 * implement plugin-yml's `libraries.json` generation: ADR-0005 rejected a
 * declarative library list outright — mistra plugins declare libraries
 * programmatically through a `loader:` class.
 */
class MistraPluginYmlPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        // NOT named `description`: inside `tasks.register<T> { }` the task's own
        // `description` member would shadow it, and `description.toModel()` would
        // fail to compile against String?.
        val extension = project.extensions.create(
            EXTENSION_NAME,
            MistraPluginDescription::class.java,
        )

        // Lazy providers, not eager reads: a build script may set `version` after
        // the `plugins { }` block, which is the common case.
        extension.name.convention(project.provider { project.name })
        extension.version.convention(project.provider { project.version.toString() })
        extension.description.convention(project.provider { project.description })

        val outputDirectory = project.layout.buildDirectory.dir("generated/mistra-plugin-yml")

        val generate = project.tasks.register<GenerateMistraPluginDescription>(TASK_NAME) {
            group = "mistra"
            this.description = "Generates ${GenerateMistraPluginDescription.DESCRIPTOR_NAME}"
            descriptor.set(project.provider { extension.toModel() })
            this.outputDirectory.set(outputDirectory)
        }

        project.plugins.withType<JavaPlugin> {
            project.extensions.getByType<SourceSetContainer>()
                .named<SourceSet>(SourceSet.MAIN_SOURCE_SET_NAME) {
                    // Wiring the task itself (not just its output directory) carries
                    // the task dependency, so `jar` generates the descriptor first.
                    resources.srcDir(generate)
                }
        }
    }

    companion object {
        const val EXTENSION_NAME = "mistra"
        const val TASK_NAME = "generateMistraPluginDescription"
    }
}
