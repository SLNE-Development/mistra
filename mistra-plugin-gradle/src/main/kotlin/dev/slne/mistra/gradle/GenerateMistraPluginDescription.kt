package dev.slne.mistra.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

/** Writes `mistra-plugin.yml` into [outputDirectory]. ADR-0016. */
@DisableCachingByDefault(because = "Writing a small YAML file is cheaper than a cache round-trip")
abstract class GenerateMistraPluginDescription : DefaultTask() {

    @get:Input
    abstract val descriptor: Property<DescriptorModel>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val model = descriptor.get()
        MistraDescriptorValidator.validate(model)
        val target = outputDirectory.file(DESCRIPTOR_NAME).get().asFile.toPath()
        DescriptorWriter.write(model, target)
    }

    companion object {
        /** Must match `DescriptorLoader.DESCRIPTOR_NAME` in mistra-server. */
        const val DESCRIPTOR_NAME = "mistra-plugin.yml"
    }
}
