package dev.slne.mistra.api.coroutine

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import net.minestom.server.MinecraftServer
import net.minestom.server.timer.ExecutionType
import net.minestom.server.timer.Task
import net.minestom.server.timer.TaskSchedule
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** A tick is 50 ms; the -25 ms centres the deadline mid-tick. */
val Int.ticks: Duration get() = (this * 50L - 25).milliseconds

/**
 * Dispatchers for plugin coroutines. ADR-0009.
 *
 * [Tick] is the default for a plugin's scope: world mutation from `launch { }`
 * is the common case and it should be the safe one. Blocking work belongs on
 * [IO].
 *
 * These always dispatch — they do not short-circuit when already on a tick
 * thread. Minestom exposes no supported way to ask "am I on a tick thread"
 * (TickThread is public but @ApiStatus.Internal), and unconditional dispatch is
 * predictable.
 */
object MistraDispatchers {

    val Tick: CoroutineDispatcher = TickDispatcher(ExecutionType.TICK_START)
    val TickEnd: CoroutineDispatcher = TickDispatcher(ExecutionType.TICK_END)

    val IO: CoroutineDispatcher = Executors.newThreadPerTaskExecutor(
        ThreadFactory { runnable -> Thread.ofVirtual().name("mistra-io-", 0).unstarted(runnable) }
    ).asCoroutineDispatcher()

    @OptIn(InternalCoroutinesApi::class)
    private class TickDispatcher(private val executionType: ExecutionType) : CoroutineDispatcher(), Delay {

        private val scheduler get() = MinecraftServer.getSchedulerManager()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            scheduler.scheduleNextTick(block, executionType)
        }

        override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
            val task = schedule(timeMillis) { with(continuation) { resumeUndispatched(Unit) } }
            continuation.invokeOnCancellation { task.cancel() }
        }

        override fun invokeOnTimeout(
            timeMillis: Long,
            block: Runnable,
            context: CoroutineContext,
        ): DisposableHandle {
            val task = schedule(timeMillis, block)
            return DisposableHandle { task.cancel() }
        }

        private fun schedule(timeMillis: Long, block: Runnable): Task = scheduler.scheduleTask(
            block,
            if (timeMillis <= 0L) TaskSchedule.immediate() else TaskSchedule.millis(timeMillis),
            TaskSchedule.stop(),
            executionType,
        )

        override fun toString() = "MistraDispatchers.${if (executionType == ExecutionType.TICK_START) "Tick" else "TickEnd"}"
    }
}
