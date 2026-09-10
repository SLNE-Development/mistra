package dev.slne.mistra.server

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.test.assertTrue

object Fixtures {
    val dir: Path = Path.of(
        requireNotNull(System.getProperty("mistra.test.plugins")) {
            "system property mistra.test.plugins is not set — check mistra-server/build.gradle.kts"
        }
    )

    fun jar(name: String): Path = dir.resolve("$name.jar")
}

class FixturesTest {
    @Test
    fun `all three fixture jars are built`() {
        listOf("alpha", "beta", "gamma").forEach {
            assertTrue(Fixtures.jar(it).exists(), "missing fixture jar: $it")
        }
    }
}
