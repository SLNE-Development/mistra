package dev.slne.mistra.server.descriptor

/**
 * Guards mistra's own identity. ADR-0004 keeps the *concept* of Paper's
 * NamespaceChecker without its Bukkit-specific prefix list.
 */
object NamespaceChecker {

    private val RESERVED_NAMES = setOf("mistra", "minestom")
    private val NAME_PATTERN = Regex("^[A-Za-z0-9_.-]+$")
    private val RESERVED_NAMESPACES = listOf("dev.slne.mistra.", "net.minestom.")

    fun validatePluginName(name: String) {
        if (name.lowercase() in RESERVED_NAMES) {
            throw InvalidDescriptorException("plugin name '$name' is reserved")
        }
        if (!NAME_PATTERN.matches(name)) {
            throw InvalidDescriptorException(
                "plugin name '$name' must match ${NAME_PATTERN.pattern} (no spaces)"
            )
        }
    }

    fun validateClassNamespace(className: String) {
        if (isReservedForLoading(className)) {
            throw InvalidDescriptorException("class '$className' is in a reserved namespace")
        }
    }

    /** True when a plugin jar must never be allowed to define this class. */
    fun isReservedForLoading(className: String): Boolean =
        RESERVED_NAMESPACES.any { className.startsWith(it) }
}
