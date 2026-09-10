package dev.slne.mistra.api.coroutine

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class TickDurationTest {

    @Test
    fun `one tick is just under 50ms`() = assertEquals(25.milliseconds, 1.ticks)

    @Test
    fun `twenty ticks is just under a second`() = assertEquals(975.milliseconds, 20.ticks)

    @Test
    fun `IO dispatches onto a virtual thread`() = runBlocking {
        val isVirtual = withContext(MistraDispatchers.IO) { Thread.currentThread().isVirtual }
        assertTrue(isVirtual)
    }
}
