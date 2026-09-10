package dev.slne.mistra.api.plugin

/** Which lifecycle phase a dependency block applies to. See ADR-0003, ADR-0007. */
enum class DependencyPhase { BOOTSTRAP, PLUGIN }

/**
 * Whether the *declaring plugin* loads before or after the dependency: `BEFORE`
 * runs the declaring plugin first (the dependency loads last), `AFTER` runs the
 * dependency first (the declaring plugin loads last).
 */
enum class LoadOrder { BEFORE, AFTER, OMIT }

interface DependencyInfo {
    val load: LoadOrder
    /** A missing required dependency disables the declaring plugin. ADR-0007. */
    val required: Boolean
    /** Whether this dependency joins the declaring plugin's classloader group. ADR-0004. */
    val joinClasspath: Boolean
}

/** Read-only view of a parsed `mistra-plugin.yml`. */
interface PluginMeta {
    val name: String
    val version: String
    val mainClass: String
    val bootstrapperClass: String?
    val loaderClass: String?
    val provides: List<String>
    val hasOpenClassloader: Boolean
    val description: String?
    val authors: List<String>
    val contributors: List<String>
    val website: String?
    val loggerPrefix: String?

    fun dependencies(phase: DependencyPhase): Map<String, DependencyInfo>

    val displayName: String get() = "$name v$version"
}
