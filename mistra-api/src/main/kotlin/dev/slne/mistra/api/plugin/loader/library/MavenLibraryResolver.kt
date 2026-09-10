package dev.slne.mistra.api.plugin.loader.library

import dev.slne.mistra.api.plugin.loader.ClassPathLibrary
import dev.slne.mistra.api.plugin.loader.LibraryLoadingException
import dev.slne.mistra.api.plugin.loader.LibraryStore
import org.eclipse.aether.RepositorySystem
import org.eclipse.aether.artifact.Artifact
import org.eclipse.aether.collection.CollectRequest
import org.eclipse.aether.graph.Dependency
import org.eclipse.aether.repository.LocalRepository
import org.eclipse.aether.repository.RemoteRepository
import org.eclipse.aether.resolution.DependencyRequest
import org.eclipse.aether.resolution.DependencyResult
import org.eclipse.aether.supplier.RepositorySystemSupplier
import org.eclipse.aether.util.artifact.JavaScopes
import org.eclipse.aether.util.filter.DependencyFilterUtils
import java.nio.file.Path

/**
 * Transitive Maven resolution via Eclipse Aether. ADR-0005.
 *
 * Artifacts are cached in a `libraries/` directory resolved against the process's
 * working directory, shared across plugins — the cache is shared, the resulting
 * classloaders are not.
 */
class MavenLibraryResolver : ClassPathLibrary {

    private val repositories = mutableListOf<RemoteRepository>()
    private val dependencies = mutableListOf<Dependency>()

    fun addRepository(repository: RemoteRepository): MavenLibraryResolver =
        apply { repositories += repository }

    fun addDependency(dependency: Dependency): MavenLibraryResolver =
        apply { dependencies += dependency }

    override fun register(store: LibraryStore) {
        val system: RepositorySystem = RepositorySystemSupplier().get()
        // (true, true) is deliberate, not an oversight: exact Paper parity per ADR-0005's
        // "Decision". These flags only govern how a dependency's *descriptor* (its POM) is
        // read while collecting the dependency graph — they tolerate an unreadable or absent
        // POM, not a missing artifact. An artifact that genuinely cannot be fetched still
        // fails resolveDependencies below and is wrapped in LibraryLoadingException. The
        // trade-off: a plugin with a dependency that has a broken/missing POM can resolve
        // "successfully" with an incomplete transitive classpath, and only fail later at
        // first use of a class that should have come from that branch. Tightening this would
        // make resolution fail against real-world artifacts with imperfect POMs, which is
        // exactly what Paper's own choice of (true, true) is avoiding.
        val session = org.eclipse.aether.util.repository.SimpleArtifactDescriptorPolicy(true, true)
            .let {
                org.apache.maven.repository.internal.MavenRepositorySystemUtils.newSession().apply {
                    setLocalRepositoryManager(
                        system.newLocalRepositoryManager(this, LocalRepository(CACHE_DIR.toFile()))
                    )
                    setArtifactDescriptorPolicy(it)
                    setSystemProperties(System.getProperties())
                }
            }

        val request = DependencyRequest(
            CollectRequest(null as Dependency?, dependencies, repositories),
            DependencyFilterUtils.classpathFilter(JavaScopes.RUNTIME),
        )

        val result: DependencyResult = try {
            system.resolveDependencies(session, request)
        } catch (e: Exception) {
            throw LibraryLoadingException("could not resolve plugin libraries: ${e.message}", e)
        }

        result.artifactResults.forEach { artifactResult ->
            val artifact: Artifact = artifactResult.artifact
            store.addLibrary(artifact.file.toPath())
        }
    }

    companion object {
        val CACHE_DIR: Path = Path.of("libraries")
        const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2/"
    }
}
