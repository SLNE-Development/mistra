package dev.slne.mistra.gradle

/**
 * ADR-0003's rules, enforced at build time.
 *
 * DELIBERATE DUPLICATION of `NamespaceChecker` and `PluginDescriptor.validate()`
 * in mistra-server. ADR-0016 explains why this is copied rather than shared, and
 * `DescriptorParityTest` is what stops the two copies drifting. If you change a
 * rule here, change it there — and the parity test will tell you if you did not.
 *
 * The one deliberate exception is the `version: unspecified` rule below, which is
 * build-time-only. It is documented at its call site and asserted, as an explicit
 * asymmetry, by `DescriptorParityTest`.
 */
object MistraDescriptorValidator {

    private val RESERVED_NAMES = setOf("mistra", "minestom")
    private val NAME_PATTERN = Regex("^[A-Za-z0-9_.-]+$")
    private val RESERVED_NAMESPACES = listOf("dev.slne.mistra.", "net.minestom.")

    /** Gradle's own default for an unset `version`. */
    private const val GRADLE_UNSPECIFIED_VERSION = "unspecified"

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

        // BUILD-TIME ONLY, deliberately absent from mistra-server. `version` defaults
        // from `project.version`, and Gradle's default for that is the literal string
        // "unspecified" — non-blank, so every rule above waves it through. That is a
        // Gradle-build smell, not something the server has any business knowing about,
        // so this rule is intentionally NOT part of the ADR-0016 parity set.
        //
        // Checked last on purpose: a descriptor that also breaks an ADR-0003 rule
        // should report that rule, not this incidental default.
        if (model.version.equals(GRADLE_UNSPECIFIED_VERSION, ignoreCase = true)) {
            throw InvalidPluginDescriptionException(
                "'version' is '${model.version}' — set `version` in your build script, " +
                    "or `version` in the mistra { } block",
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
