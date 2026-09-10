package dev.slne.mistra.server

import dev.slne.mistra.server.config.AuthConfig
import dev.slne.mistra.server.config.ServerConfig
import kotlinx.coroutines.runBlocking
import net.minestom.server.MinecraftServer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Boots the real pipeline. Uses a random high port so a developer's running
 * server does not collide with it.
 *
 * Only `delta.jar` is deployed here (not alpha/beta) — alpha's main class is a
 * plain Java class, not a MistraPlugin, so constructing it throws and cascades
 * into disabling beta. That construct-failure cascade is real behaviour, but
 * it belongs in a test that asserts something about it, not in this
 * happy-path boot test. Multi-plugin coverage already exists in
 * PluginDiscoveryTest and IsolationTest.
 */
class EndToEndTest {

    /**
     * Polls for [key] rather than sleeping a fixed amount: the assertion is "this
     * eventually happens", and a fixed sleep either wastes time or goes flaky under a
     * loaded CI box. Returns null if it never appears.
     */
    private fun awaitProperty(key: String, timeoutMs: Long = 10_000): String? {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            System.getProperty(key)?.let { return it }
            Thread.sleep(20)
        }
        return System.getProperty(key)
    }

    @Test
    fun `boots, runs hooks in order, and shuts down`(@TempDir dir: Path) = runBlocking {
        System.clearProperty("mistra.test.hooks")
        System.clearProperty("mistra.test.tick")
        val bootThread = Thread.currentThread().name
        try {
            val plugins = dir.resolve("plugins").createDirectories()
            Fixtures.jar("delta").copyTo(plugins.resolve("delta.jar"))

            val config = ServerConfig(
                host = "127.0.0.1",
                port = 0,                       // ephemeral: let the OS choose
                auth = AuthConfig("offline", ""),
                pluginsDirectoryName = plugins.toString(),
            )

            val server = MistraServer(config)
            try {
                server.boot()

                assertEquals("onInit,onStart,", System.getProperty("mistra.test.hooks"))
                assertTrue(plugins.resolve("Delta").exists(), "data directory must be created")
                assertTrue(
                    MinecraftServer.getGlobalEventHandler().children.any { it.name == "mistra:Delta" },
                    "the plugin's event node must be attached",
                )

                // ADR-0009: MistraDispatchers.Tick is the default dispatcher of every
                // plugin scope, so Delta's `launch { }` in onInit must actually reach
                // TickDispatcher.dispatch and run on a Minestom tick thread. Only a live
                // server can exercise that, which is why it is asserted here.
                val tickThread = awaitProperty("mistra.test.tick")
                assertNotNull(tickThread, "the plugin's launch { } never ran on the tick dispatcher")
                assertNotEquals(
                    bootThread, tickThread,
                    "launch { } must have been dispatched onto a tick thread, not run inline on the booting thread",
                )
            } finally {
                server.shutdown()
            }

            assertEquals("onInit,onStart,onStop,", System.getProperty("mistra.test.hooks"))
            assertTrue(
                MinecraftServer.getGlobalEventHandler().children.none { it.name == "mistra:Delta" },
                "the plugin's event node must be detached on teardown",
            )
        } finally {
            // The JVM is shared with every other test — leave no global state behind,
            // pass or fail.
            System.clearProperty("mistra.test.hooks")
            System.clearProperty("mistra.test.tick")
        }
    }
}
