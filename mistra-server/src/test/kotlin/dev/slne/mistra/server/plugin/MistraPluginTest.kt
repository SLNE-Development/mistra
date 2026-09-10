package dev.slne.mistra.server.plugin

import dev.slne.mistra.api.plugin.MistraPlugin
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertTrue

class MistraPluginTest {

    private class TouchesContextInConstructor : MistraPlugin() {
        val captured: String = meta.name  // illegal: context not injected yet
    }

    @Test
    fun `touching the context from the constructor fails with a clear message`() {
        val ex = assertThrows<IllegalStateException> { TouchesContextInConstructor() }
        assertTrue(ex.message!!.contains("constructor"), ex.message)
    }

    private class WellBehaved : MistraPlugin()

    @Test
    fun `a plugin that does not touch the context constructs fine`() {
        WellBehaved()
    }
}
