package dev.slne.mistra.gradle

import org.spongepowered.configurate.ConfigurationNode
import org.spongepowered.configurate.yaml.NodeStyle
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.nio.file.Files
import java.nio.file.Path

/**
 * Writes ADR-0003's descriptor through the same Configurate library that
 * `DescriptorLoader` reads it with, so what is emitted is parseable by
 * construction. ADR-0016.
 */
object DescriptorWriter {

    fun write(model: DescriptorModel, target: Path) {
        target.parent?.let(Files::createDirectories)

        val loader = YamlConfigurationLoader.builder()
            .path(target)
            .nodeStyle(NodeStyle.BLOCK)
            .indent(2)
            .build()

        val root = loader.createNode()

        root.node("name").set(model.name)
        root.node("version").set(model.version)
        root.node("main").set(model.main)

        model.bootstrapper?.let { root.node("bootstrapper").set(it) }
        model.loader?.let { root.node("loader").set(it) }

        if (model.provides.isNotEmpty()) {
            root.node("provides").setList(String::class.java, model.provides)
        }
        // false is the ADR-0003 default; writing it would be noise.
        if (model.hasOpenClassloader) root.node("has-open-classloader").set(true)

        model.description?.let { root.node("description").set(it) }
        if (model.authors.isNotEmpty()) {
            root.node("authors").setList(String::class.java, model.authors)
        }
        if (model.contributors.isNotEmpty()) {
            root.node("contributors").setList(String::class.java, model.contributors)
        }
        model.website?.let { root.node("website").set(it) }
        model.prefix?.let { root.node("prefix").set(it) }

        if (model.bootstrapDependencies.isNotEmpty() || model.pluginDependencies.isNotEmpty()) {
            val dependencies = root.node("dependencies")
            writeSection(dependencies.node("bootstrap"), model.bootstrapDependencies)
            writeSection(dependencies.node("plugin"), model.pluginDependencies)
        }

        loader.save(root)
    }

    private fun writeSection(section: ConfigurationNode, dependencies: List<DependencyModel>) {
        dependencies.forEach { dependency ->
            val node = section.node(dependency.name)
            // Absent `load` means OMIT on the reading side, so only write a real order.
            if (dependency.load != LoadOrder.OMIT) {
                node.node("load").set(dependency.load.name.lowercase())
            }
            // Always written, even at their defaults: a dependency left entirely
            // default would otherwise be an empty mapping, which Configurate does
            // not reliably round-trip. ADR-0016.
            node.node("required").set(dependency.required)
            node.node("join-classpath").set(dependency.joinClasspath)
        }
    }
}
