package dev.slne.mistra.gradle

import org.gradle.api.GradleException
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

        // NOT named `outputDirectory`: the task property of that name is an implicit
        // receiver member inside the blocks below, and two spellings of the same
        // directory in one file is one too many.
        val generatedResourcesDir = project.layout.buildDirectory.dir("generated/mistra-plugin-yml")

        val generate = project.tasks.register<GenerateMistraPluginDescription>(TASK_NAME) {
            group = "mistra"
            this.description = "Generates ${GenerateMistraPluginDescription.DESCRIPTOR_NAME}"
            descriptor.set(project.provider { extension.toModel() })
            outputDirectory.set(generatedResourcesDir)
        }

        project.plugins.withType<JavaPlugin> {
            project.extensions.getByType<SourceSetContainer>()
                .named<SourceSet>(SourceSet.MAIN_SOURCE_SET_NAME) {
                    // Snapshot the author's own resource roots BEFORE wiring ours in,
                    // so the migration check below can never see the generated one.
                    // This configure action runs when the main source set is realized,
                    // i.e. after the build script has had its say about srcDirs.
                    val authored = resources.srcDirs.toList()

                    // Wiring the task itself (not just its output directory) carries
                    // the task dependency, so `jar` generates the descriptor first.
                    resources.srcDir(generate)

                    generate.configure { task ->
                        // Lazily, at execution: a hand-written descriptor left behind by
                        // an author migrating to this plugin would otherwise reach
                        // `processResources` as a second `mistra-plugin.yml` and fail
                        // there under Gradle 9 with a message naming neither this plugin
                        // nor the stale file.
                        task.doFirst {
                            val generated = generatedResourcesDir.get().asFile
                            authored.asSequence()
                                .filter { it != generated }
                                .map { it.resolve(GenerateMistraPluginDescription.DESCRIPTOR_NAME) }
                                .firstOrNull { it.isFile }
                                ?.let { stale ->
                                    throw GradleException(
                                        "a hand-written " +
                                            "${GenerateMistraPluginDescription.DESCRIPTOR_NAME} exists " +
                                            "at $stale. The $PLUGIN_ID plugin generates that file now, " +
                                            "and two copies collide in processResources — delete it " +
                                            "and move its contents into the $EXTENSION_NAME { } block.",
                                    )
                                }
                        }
                    }
                }
        }
    }

    companion object {
        const val EXTENSION_NAME = "mistra"
        const val TASK_NAME = "generateMistraPluginDescription"

        /** Must match the id declared in this module's `gradlePlugin { }` block. */
        const val PLUGIN_ID = "dev.slne.mistra.plugin-yml"
    }
}
