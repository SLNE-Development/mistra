package dev.slne.mistra.gradle

/**
 * ADR-0003's rules, enforced at build time.
 *
 * DELIBERATE DUPLICATION of `NamespaceChecker` and `PluginDescriptor.validate()`
 * in mistra-server. ADR-0016 explains why this is copied rather than shared, and
 * `DescriptorParityTest` is what stops the two copies drifting. If you change a
 * rule here, change it there — and the parity test will tell you if you did not.
 */
object MistraDescriptorValidator {

    private val RESERVED_NAMES = setOf("mistra", "minestom")
    private val NAME_PATTERN = Regex("^[A-Za-z0-9_.-]+$")
    private val RESERVED_NAMESPACES = listOf("dev.slne.mistra.", "net.minestom.")

    fun validate(model: DescriptorModel) {
        if (model.name.isBlank()) throw InvalidPluginDescriptionException("'name' is required")
        if (model.version.isBlank()) throw InvalidPluginDescriptionException("'version' is required")
        if (model.main.isBlank()) throw InvalidPluginDescriptionException("'main' is required")

        validatePluginName(model.name)
        validateClassNamespace(model.main)
        model.bootstrapper?.let(::validateClassNamespace)
        model.loader?.let(::validateClassNamespace)

        model.provides.forEach(::validatePluginName)

        val declared = (model.bootstrapDependencies + model.pluginDependencies).map { it.name }
        if (model.name in declared) {
            throw InvalidPluginDescriptionException(
                "plugin '${model.name}' declares a dependency on itself",
            )
        }

        if (model.name in model.provides) {
            throw InvalidPluginDescriptionException(
                "plugin '${model.name}' declares a 'provides' alias for itself",
            )
        }
    }

    private fun validatePluginName(name: String) {
        if (name.lowercase() in RESERVED_NAMES) {
            throw InvalidPluginDescriptionException("plugin name '$name' is reserved")
        }
        if (!NAME_PATTERN.matches(name)) {
            throw InvalidPluginDescriptionException(
                "plugin name '$name' must match ${NAME_PATTERN.pattern} (no spaces)",
            )
        }
    }

    private fun validateClassNamespace(className: String) {
        if (RESERVED_NAMESPACES.any { className.startsWith(it) }) {
            throw InvalidPluginDescriptionException("class '$className' is in a reserved namespace")
        }
    }
}
