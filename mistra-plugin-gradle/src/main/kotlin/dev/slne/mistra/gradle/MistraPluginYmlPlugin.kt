package dev.slne.mistra.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Generates `mistra-plugin.yml` from the Gradle build. ADR-0016.
 *
 * The descriptor schema is ADR-0003's. This plugin deliberately does NOT
 * implement plugin-yml's `libraries.json` generation: ADR-0005 rejected a
 * declarative library list outright.
 */
class MistraPluginYmlPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        TODO("Tasks 4-6 fill this in")
    }
}
