package fixture.delta

import dev.slne.mistra.api.plugin.MistraPlugin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DeltaPlugin : MistraPlugin() {

    override suspend fun onInit() {
        record("onInit")
        check(dataDirectory.toString().isNotEmpty())
        events.node // must exist by now

        // ADR-0009: the plugin IS a CoroutineScope and MistraDispatchers.Tick is its
        // default dispatcher, so this reaches TickDispatcher.dispatch and then, via
        // delay, scheduleResumeAfterDelay. Recording the thread rather than a flag lets
        // the test prove it was genuinely dispatched onto a tick thread instead of
        // running inline on the booting thread. One tick of delay, so the assertion
        // stays cheap; the test waits for the marker rather than sleeping a fixed time.
        launch {
            delay(50)
            System.setProperty("mistra.test.tick", Thread.currentThread().name)
        }
    }

    override suspend fun onStart() = record("onStart")

    override suspend fun onStop() = record("onStop")

    private fun record(hook: String) {
        val key = "mistra.test.hooks"
        System.setProperty(key, (System.getProperty(key) ?: "") + "$hook,")
    }
}
