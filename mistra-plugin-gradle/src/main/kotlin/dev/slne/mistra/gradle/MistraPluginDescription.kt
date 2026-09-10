package dev.slne.mistra.gradle

import org.gradle.api.Action
import org.gradle.api.Named
import org.gradle.api.NamedDomainObjectContainer
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import javax.inject.Inject

/**
 * One entry in `bootstrapDependencies { }` or `pluginDependencies { }`.
 *
 * The three knobs are left unset rather than given conventions, and defaulted at
 * read time. That mirrors the server's own `DependencyEntry`, which stores
 * nullable fields and resolves `?: true` on read, and it sidesteps the fact that
 * Gradle's managed properties are not yet injected while an `init` block runs.
 */
abstract class MistraDependency(private val dependencyName: String) : Named {

    override fun getName(): String = dependencyName

    abstract val load: Property<LoadOrder>
    abstract val required: Property<Boolean>
    abstract val joinClasspath: Property<Boolean>

    internal fun toModel(): DependencyModel = DependencyModel(
        name = dependencyName,
        load = load.getOrElse(LoadOrder.OMIT),
        required = required.getOrElse(true),
        joinClasspath = joinClasspath.getOrElse(true),
    )
}

/** The `mistra { }` extension. Field set is ADR-0003's. */
abstract class MistraPluginDescription @Inject constructor(objects: ObjectFactory) {

    abstract val name: Property<String>
    abstract val version: Property<String>
    abstract val main: Property<String>
    abstract val bootstrapper: Property<String>
    abstract val loader: Property<String>
    abstract val provides: ListProperty<String>
    abstract val hasOpenClassloader: Property<Boolean>
    abstract val description: Property<String>
    abstract val authors: ListProperty<String>
    abstract val contributors: ListProperty<String>
    abstract val website: Property<String>
    abstract val prefix: Property<String>

    /** ADR-0003's two sections, kept apart rather than keyed by phase. */
    val bootstrapDependencies: NamedDomainObjectContainer<MistraDependency> =
        objects.domainObjectContainer(MistraDependency::class.java)

    val pluginDependencies: NamedDomainObjectContainer<MistraDependency> =
        objects.domainObjectContainer(MistraDependency::class.java)

    fun bootstrapDependencies(action: Action<NamedDomainObjectContainer<MistraDependency>>) {
        action.execute(bootstrapDependencies)
    }

    fun pluginDependencies(action: Action<NamedDomainObjectContainer<MistraDependency>>) {
        action.execute(pluginDependencies)
    }

    internal fun toModel(): DescriptorModel = DescriptorModel(
        name = name.getOrElse(""),
        version = version.getOrElse(""),
        main = main.getOrElse(""),
        bootstrapper = bootstrapper.orNull,
        loader = loader.orNull,
        provides = provides.getOrElse(emptyList()),
        hasOpenClassloader = hasOpenClassloader.getOrElse(false),
        description = description.orNull,
        authors = authors.getOrElse(emptyList()),
        contributors = contributors.getOrElse(emptyList()),
        website = website.orNull,
        prefix = prefix.orNull,
        bootstrapDependencies = bootstrapDependencies.map { it.toModel() },
        pluginDependencies = pluginDependencies.map { it.toModel() },
    )
}
