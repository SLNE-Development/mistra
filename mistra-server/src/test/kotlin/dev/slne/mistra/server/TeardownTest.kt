package dev.slne.mistra.server

import dev.slne.mistra.server.config.AuthConfig
import dev.slne.mistra.server.config.ServerConfig
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.graph.TestMeta
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.nio.file.Path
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
}
