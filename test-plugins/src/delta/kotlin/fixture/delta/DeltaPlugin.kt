package fixture.delta

import dev.slne.mistra.api.plugin.MistraPlugin

class DeltaPlugin : MistraPlugin() {

    override suspend fun onInit() {
        record("onInit")
        check(dataDirectory.toString().isNotEmpty())
        events.node // must exist by now
    }

    override suspend fun onStart() = record("onStart")

    override suspend fun onStop() = record("onStop")

    private fun record(hook: String) {
        val key = "mistra.test.hooks"
        System.setProperty(key, (System.getProperty(key) ?: "") + "$hook,")
    }
}
