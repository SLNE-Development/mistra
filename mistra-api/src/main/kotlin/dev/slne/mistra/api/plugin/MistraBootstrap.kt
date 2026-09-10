package dev.slne.mistra.api.plugin

/**
 * Declared as `bootstrapper:` in mistra-plugin.yml. Optional. ADR-0006.
 *
 * Lives on its own class, not on MistraPlugin, because at bootstrap time no
 * MinecraftServer manager exists and a plugin instance holding server state
 * would be observing a half-built server.
 */
interface MistraBootstrap {

    suspend fun bootstrap(context: BootstrapContext) {}

    /**
     * Optionally construct the plugin yourself — use this to pass constructor
     * arguments. Return null (the default) to let mistra instantiate the `main:`
     * class via its no-arg constructor.
     */
    fun createPlugin(context: BootstrapContext): MistraPlugin? = null
}
