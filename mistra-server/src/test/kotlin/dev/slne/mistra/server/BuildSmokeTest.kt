package dev.slne.mistra.server

import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class BuildSmokeTest {
    @Test
    fun `runs on java 25 or newer`() {
        val major = Runtime.version().feature()
        assertTrue(major >= 25, "expected Java 25+, got $major")
    }
}
