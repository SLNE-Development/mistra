package dev.slne.mistra.server

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.classloader.MistraClassLoaderStorage
import dev.slne.mistra.server.classloader.MistraPluginClassLoader
import dev.slne.mistra.server.config.AuthConfig
import dev.slne.mistra.server.config.ServerConfig
import dev.slne.mistra.server.descriptor.DescriptorLoader
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.graph.DependencyGraph
import dev.slne.mistra.server.graph.TestMeta
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.test.assertFails
import kotlin.test.assertFalse

class TeardownTest {

    @Test
    fun `teardown cancels the plugin job`() = runTest {
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        val job = SupervisorJob()
        val provider = PluginProvider(TestMeta("Alpha"), Path.of("a.jar"), null, Path.of("data"))
            .apply { this.job = job }

        server.teardown(provider)

        assertFalse(job.isActive, "the plugin scope must be cancelled")
    }

    @Test
    fun `teardown is safe when the plugin holds nothing`() = runTest {
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        // A bootstrap-phase failure: no instance, no job, no events. ADR-0008.
        server.teardown(PluginProvider(TestMeta("Alpha"), Path.of("a.jar"), null, Path.of("data")))
    }

    @Test
    fun `teardown actually closes the plugin's classloader`() = runTest {
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        val storage = MistraClassLoaderStorage()
        val path = Fixtures.jar("alpha")
        val meta = JarFile(path.toFile()).use { DescriptorLoader.load(it, path) }
        val loader = MistraPluginClassLoader(meta, path, javaClass.classLoader, null)

        // Wire it into a group the way boot's refreshGroups() would, so this also
        // covers teardown's now-guarded storage.unregister call actually running
        // against a loader that was really registered.
        val graph = DependencyGraph(DependencyPhase.PLUGIN).apply { add(meta) }
        loader.refreshGroup(storage, graph)

        val provider = PluginProvider(meta, path, loader, Path.of("data"))

        server.teardown(provider)

        // ADR-0008: a plugin disabled during bootstrap (instance never exists) still
        // must have its classloader closed. A closed URLClassLoader cannot load
        // classes any more — on Windows this also proves the jar's file handle was
        // actually released, not merely marked closed.
        assertFails("closed classloader must not be able to load classes any more") {
            loader.loadClass("fixture.alpha.AlphaApi")
        }
    }
}
