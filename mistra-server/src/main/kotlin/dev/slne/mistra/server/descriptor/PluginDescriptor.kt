package dev.slne.mistra.server.descriptor

import dev.slne.mistra.api.plugin.DependencyInfo
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.LoadOrder
import dev.slne.mistra.api.plugin.PluginMeta
import org.spongepowered.configurate.objectmapping.ConfigSerializable
import org.spongepowered.configurate.objectmapping.meta.Required
import org.spongepowered.configurate.objectmapping.meta.Setting

class InvalidDescriptorException(message: String) : Exception(message)

@ConfigSerializable
data class DependencyEntry(
    // Kotlin reflection needs these accessible (not `private`) so Configurate's
    // kotlin object-mapper can read defaults back for absent nodes. See task-2-report.md.
    @Setting("load") val loadOrNull: LoadOrder? = null,
    @Setting("required") val requiredOrNull: Boolean? = null,
    @Setting("join-classpath") val joinClasspathOrNull: Boolean? = null,
) : DependencyInfo {
    override val load: LoadOrder get() = loadOrNull ?: LoadOrder.OMIT
    override val required: Boolean get() = requiredOrNull ?: true
    override val joinClasspath: Boolean get() = joinClasspathOrNull ?: true
}

/**
 * The `dependencies:` block, split into its two named sections rather than keyed by
 * [DependencyPhase] directly. Configurate's kotlin object-mapper cannot deserialize a
 * `Map<DependencyPhase, Map<String, DependencyEntry>>` data-class property (nested generic
 * map-of-map fails with "Raw types are not supported for collections") -- see task-2-report.md.
 */
@ConfigSerializable
data class DependencyBlock(
    @Setting("bootstrap") val bootstrap: Map<String, DependencyEntry> = emptyMap(),
    @Setting("plugin") val plugin: Map<String, DependencyEntry> = emptyMap(),
)

@ConfigSerializable
data class PluginDescriptor(
    // Same accessibility note as DependencyEntry above.
    @Required @Setting("name") val nameField: String = "",
    @Required @Setting("version") val versionField: String = "",
    @Required @Setting("main") val mainField: String = "",
    @Setting("bootstrapper") override val bootstrapperClass: String? = null,
    @Setting("loader") override val loaderClass: String? = null,
    @Setting("provides") override val provides: List<String> = emptyList(),
    @Setting("has-open-classloader") override val hasOpenClassloader: Boolean = false,
    @Setting("description") override val description: String? = null,
    @Setting("authors") override val authors: List<String> = emptyList(),
    @Setting("contributors") override val contributors: List<String> = emptyList(),
    @Setting("website") override val website: String? = null,
    @Setting("prefix") override val loggerPrefix: String? = null,
    @Setting("dependencies")
    val dependencyBlock: DependencyBlock = DependencyBlock(),
) : PluginMeta {

    override val name: String get() = nameField
    override val version: String get() = versionField
    override val mainClass: String get() = mainField

    override fun dependencies(phase: DependencyPhase): Map<String, DependencyInfo> =
        when (phase) {
            DependencyPhase.BOOTSTRAP -> dependencyBlock.bootstrap
            DependencyPhase.PLUGIN -> dependencyBlock.plugin
        }

    /** ADR-0003. Called by [DescriptorLoader] immediately after deserialization. */
    fun validate() {
        if (nameField.isBlank()) throw InvalidDescriptorException("'name' is required")
        if (versionField.isBlank()) throw InvalidDescriptorException("'version' is required")
        if (mainField.isBlank()) throw InvalidDescriptorException("'main' is required")

        NamespaceChecker.validatePluginName(nameField)
        NamespaceChecker.validateClassNamespace(mainField)
        bootstrapperClass?.let(NamespaceChecker::validateClassNamespace)
        loaderClass?.let(NamespaceChecker::validateClassNamespace)

        provides.forEach(NamespaceChecker::validatePluginName)

        if (name in dependencies(DependencyPhase.BOOTSTRAP) ||
            name in dependencies(DependencyPhase.PLUGIN)
        ) {
            throw InvalidDescriptorException("plugin '$name' declares a dependency on itself")
        }

        if (name in provides) {
            throw InvalidDescriptorException("plugin '$name' declares a 'provides' alias for itself")
        }
    }
}
