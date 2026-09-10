package dev.slne.mistra.gradle

import java.io.Serializable

/**
 * Mirrors `dev.slne.mistra.api.plugin.LoadOrder`. Deliberately duplicated rather
 * than depended upon — see ADR-0016.
 */
enum class LoadOrder { BEFORE, AFTER, OMIT }

/** One entry under `dependencies.bootstrap` or `dependencies.plugin`. ADR-0003. */
data class DependencyModel(
    val name: String,
    val load: LoadOrder,
    val required: Boolean,
    val joinClasspath: Boolean,
) : Serializable

/**
 * A flat, serializable snapshot of the `mistra { }` extension, taken at task
 * configuration time. The task holds this as an `@Input`, which is why it must be
 * `Serializable` with value equality — hence data classes rather than Gradle
 * `Property` types crossing the task boundary.
 */
data class DescriptorModel(
    val name: String,
    val version: String,
    val main: String,
    val bootstrapper: String?,
    val loader: String?,
    val provides: List<String>,
    val hasOpenClassloader: Boolean,
    val description: String?,
    val authors: List<String>,
    val contributors: List<String>,
    val website: String?,
    val prefix: String?,
    val bootstrapDependencies: List<DependencyModel>,
    val pluginDependencies: List<DependencyModel>,
) : Serializable
