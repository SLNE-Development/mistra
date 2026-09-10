package dev.slne.mistra.server.config

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals

class ConfigResolverTest {

    private fun resolve(
        file: Path,
        env: Map<String, String> = emptyMap(),
        sys: Map<String, String> = emptyMap(),
        cli: Array<String> = emptyArray(),
    ) = ConfigResolver.resolve(file, env, sys, cli)

    @Test
    fun `writes and reads defaults when no file exists`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        val config = resolve(file)

        assertEquals("0.0.0.0", config.host)
        assertEquals(25565, config.port)
        assertEquals("offline", config.auth.mode)
        assertEquals(true, file.exists(), "a commented server.yml must be generated on first run")
    }

    @Test
    fun `reads values from the file`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("host: 127.0.0.1\nport: 30000\nauth:\n  mode: online\n")

        val config = resolve(file)
        assertEquals("127.0.0.1", config.host)
        assertEquals(30000, config.port)
        assertEquals("online", config.auth.mode)
    }

    @Test
    fun `env overrides the file`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("port: 30000\n")

        assertEquals(31000, resolve(file, env = mapOf("MISTRA_PORT" to "31000")).port)
    }

    @Test
    fun `system properties override env`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("port: 30000\n")

        val config = resolve(
            file,
            env = mapOf("MISTRA_PORT" to "31000"),
            sys = mapOf("mistra.port" to "32000"),
        )
        assertEquals(32000, config.port)
    }

    @Test
    fun `cli args override everything`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("port: 30000\n")

        val config = resolve(
            file,
            env = mapOf("MISTRA_PORT" to "31000"),
            sys = mapOf("mistra.port" to "32000"),
            cli = arrayOf("--port", "33000"),
        )
        assertEquals(33000, config.port)
    }

    @Test
    fun `velocity secret can come from the environment`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("auth:\n  mode: velocity\n")

        val config = resolve(file, env = mapOf("MISTRA_AUTH_SECRET" to "s3cret"))
        assertEquals("s3cret", config.auth.secret)
    }

    @Test
    fun `rejects an unknown auth mode`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        file.writeText("auth:\n  mode: banana\n")

        val ex = org.junit.jupiter.api.assertThrows<IllegalArgumentException> { resolve(file) }
        kotlin.test.assertTrue(ex.message!!.contains("banana"))
    }

    @Test
    fun `rejects a non-numeric port override`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")

        val ex = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            resolve(file, cli = arrayOf("--port", "abc"))
        }
        kotlin.test.assertTrue(ex.message!!.contains("abc"))
    }

    @Test
    fun `does not rewrite an existing config file`(@TempDir dir: Path) {
        val file = dir.resolve("server.yml")
        val original = "# operator note: do not touch\nhost: 127.0.0.1\nport: 30000\n"
        file.writeText(original)

        resolve(file)

        assertEquals(original, file.readText())
    }
}
