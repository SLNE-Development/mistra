package dev.slne.mistra.server

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.MistraPlugin
import dev.slne.mistra.server.classloader.MistraClassLoaderStorage
import dev.slne.mistra.server.classloader.MistraPluginClassLoader
import dev.slne.mistra.server.config.AuthConfig
import dev.slne.mistra.server.config.ServerConfig
import dev.slne.mistra.server.descriptor.DescriptorLoader
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.graph.DependencyGraph
import dev.slne.mistra.server.graph.TestMeta
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.jar.JarFile
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TeardownTest {

    /** Records onStop, and lets a test observe the world at the moment it runs. */
    private class StopRecorder(private val whileStopping: () -> Unit = {}) : MistraPlugin() {
        var stopCount = 0
        var failOnStop = false

        override suspend fun onStop() {
            stopCount++
            whileStopping()
            if (failOnStop) error("boom in onStop")
        }
    }

    private fun provider(plugin: MistraPlugin?, job: CompletableJob?, entered: Boolean) =
        PluginProvider(TestMeta("Alpha"), Path.of("a.jar"), null, Path.of("data")).apply {
            this.plugin = plugin
            this.job = job
            this.enteredStartHook = entered
        }

    @Test
    fun `teardown runs onStop for a plugin disabled after it entered a start hook`() = runTest {
        // ADR-0008's teardown table, row "onStart, or later at runtime":
        // onStop best-effort, THEN cancel scope -> detach node -> close loader.
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        val job = SupervisorJob()
        var scopeAliveDuringStop = false
        val plugin = StopRecorder { scopeAliveDuringStop = job.isActive }

        server.teardown(provider(plugin, job, entered = true))

        assertEquals(1, plugin.stopCount, "a cascade-disabled plugin must be told to close what it opened")
        assertTrue(scopeAliveDuringStop, "onStop suspends — its scope must still be alive when it runs")
        assertFalse(job.isActive, "and cancelled afterwards")
    }

    @Test
    fun `teardown does NOT run onStop for a plugin disabled during onInit`() = runTest {
        // Same table, row "onInit": constructed, never entered a start hook. Authors
        // must be able to assume onStop implies a prior successful onInit.
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        val plugin = StopRecorder()

        server.teardown(provider(plugin, SupervisorJob(), entered = false))

        assertEquals(0, plugin.stopCount)
    }

    @Test
    fun `a failing onStop does not abort the rest of the release`() = runTest {
        val server = MistraServer(ServerConfig(auth = AuthConfig("offline", "")))
        val job = SupervisorJob()
        val plugin = StopRecorder().apply { failOnStop = true }

        server.teardown(provider(plugin, job, entered = true))

        assertEquals(1, plugin.stopCount)
        assertFalse(job.isActive, "teardown must continue past a failing onStop")
    }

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
