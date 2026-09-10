package dev.slne.mistra.server

import dev.slne.mistra.api.coroutine.MistraDispatchers
import dev.slne.mistra.api.plugin.BootstrapContext
import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.api.plugin.MistraBootstrap
import dev.slne.mistra.api.plugin.MistraPlugin
import dev.slne.mistra.api.plugin.PluginContext
import dev.slne.mistra.api.plugin.PluginMeta
import dev.slne.mistra.api.plugin.ServerConfigView
import dev.slne.mistra.api.event.PluginEventRegistry
import dev.slne.mistra.server.classloader.MistraClassLoaderStorage
import dev.slne.mistra.server.config.ServerConfig
import dev.slne.mistra.server.discovery.PluginDiscovery
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.discovery.PluginState
import dev.slne.mistra.server.event.PluginEventRegistryImpl
import dev.slne.mistra.server.lifecycle.PhaseEngine
import dev.slne.mistra.server.lifecycle.PluginRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.kyori.adventure.text.logger.slf4j.ComponentLogger
import net.minestom.server.Auth
import net.minestom.server.MinecraftServer
import org.slf4j.LoggerFactory
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

class MistraServer(private val config: ServerConfig) {

    private val logger = LoggerFactory.getLogger(MistraServer::class.java)

    /** Parent of every plugin scope, so shutdown always cancels them. ADR-0009. */
    private val rootJob = SupervisorJob()

    private val storage = MistraClassLoaderStorage()
    private lateinit var registry: PluginRegistry
    private lateinit var engine: PhaseEngine
    private lateinit var minecraftServer: MinecraftServer

    /**
     * Guards shutdown()'s idempotence. A Mutex (rather than an AtomicBoolean
     * compare-and-set) so a second caller genuinely WAITS for the first
     * shutdown to finish instead of returning immediately — ADR-0008: shutdown
     * is never abortable, and a caller racing the JVM shutdown hook must not
     * see truncated work.
     */
    private val shutdownLock = Mutex()
    private var shutdownComplete = false

    suspend fun boot() {
        val providers = PluginDiscovery(
            pluginsDirectory = config.pluginsDirectory,
            dataRoot = config.pluginsDirectory,
            parent = javaClass.classLoader,
        ).discover()

        registry = PluginRegistry(providers)
        engine = PhaseEngine(registry, ::teardown)

        dropUnresolvable(DependencyPhase.BOOTSTRAP)
        refreshGroups(DependencyPhase.BOOTSTRAP)
        runBootstrapPhase()

        // === MinecraftServer.init(auth) === ADR-0006
        minecraftServer = MinecraftServer.init(buildAuth())

        dropUnresolvable(DependencyPhase.PLUGIN)
        refreshGroups(DependencyPhase.PLUGIN)
        constructPlugins()

        engine.runPhase("onInit") { provider ->
            provider.plugin?.onInit()
            // AFTER onInit returns, never before: a plugin that threw inside onInit must
            // not get an onStop from the teardown path. ADR-0008's teardown table.
            provider.enteredStartHook = true
            provider.state = PluginState.INITIALISED
        }

        // === server.start(host, port) === ADR-0006
        minecraftServer.start(config.host, config.port)

        engine.runPhase("onStart") { provider ->
            provider.plugin?.onStart()
            provider.state = PluginState.STARTED
        }

        logger.info(
            "Enabled {}/{} plugins. Listening on {}:{}",
            registry.active.size, registry.all.size, config.host, config.port,
        )
    }

    suspend fun shutdown() {
        shutdownLock.withLock {
            // A second, losing caller (e.g. the JVM shutdown hook racing an explicit
            // shutdown() from boot's failure path) must block here until the first
            // caller's work is genuinely done, then return without redoing it —
            // never race ahead of it. ADR-0008: shutdown is never abortable.
            if (shutdownComplete) return@withLock
            logger.info("Shutting down")

            // If boot() failed before registry/engine were assigned, there is
            // nothing resolved yet to run onStop for or tear down — attempting to
            // use them would throw UninitializedPropertyAccessException and hide
            // the real boot failure from the operator.
            if (::registry.isInitialized && ::engine.isInitialized) {
                // onStop runs BEFORE stopCleanly() so the scheduler backing the tick
                // dispatchers is still alive. ADR-0006.
                val failures = engine.runPhase("onStop", reversed = true, continueOnFailure = true) { provider ->
                    if (provider.enteredStartHook && !provider.stopHookInvoked) {
                        provider.stopHookInvoked = true
                        provider.plugin?.onStop()
                    }
                    provider.state = PluginState.STOPPED
                }

                // Every remaining plugin still gets its resources released even if an
                // earlier provider's teardown throws. ADR-0008: shutdown never aborts.
                registry.all.forEach { provider -> teardownQuietly(provider) }

                if (failures.isNotEmpty()) {
                    logger.warn("Shutdown completed with {} error(s)", failures.size)
                }
            } else {
                logger.warn("Boot did not get far enough to have anything to tear down")
            }

            // Calling stopCleanly() on a server that was never init()'d is its own
            // failure mode — only do it if MinecraftServer.init(auth) actually ran.
            if (::minecraftServer.isInitialized) {
                MinecraftServer.stopCleanly()
            }

            shutdownComplete = true
        }
    }

    /** ADR-0008's teardown table: release exactly what this plugin actually holds. */
    internal suspend fun teardown(provider: PluginProvider) {
        // "onStart, or later at runtime": onStop best-effort, THEN cancel scope -> detach
        // node -> close loader. It runs before the job is cancelled because onStop
        // suspends and needs its scope alive; it is gated on enteredStartHook because a
        // plugin that never completed onInit has nothing to stop; and it is swallowed
        // because this is a release path that must not abort partway and leak the rest.
        // stopHookInvoked keeps a normally-stopped plugin from being stopped twice —
        // shutdown() runs the onStop phase before it tears anything down.
        if (provider.enteredStartHook && !provider.stopHookInvoked) {
            provider.stopHookInvoked = true
            try {
                provider.plugin?.onStop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logger.error("{} failed onStop while being disabled", provider.meta.name, e)
            }
        }

        provider.job?.let { job ->
            job.cancel()
            withTimeoutOrNull(SCOPE_JOIN_TIMEOUT_MS) { job.join() }
                ?: logger.warn("Coroutines of {} did not finish within {}ms", provider.meta.name, SCOPE_JOIN_TIMEOUT_MS)
        }
        provider.job = null

        provider.events?.let { events ->
            runCatching { events.detach(MinecraftServer.getGlobalEventHandler()) }
                .onFailure { logger.debug("Could not detach event node for {}", provider.meta.name, it) }
        }
        provider.events = null

        provider.classLoader?.let { loader ->
            runCatching { storage.unregister(loader) }
                .onFailure { logger.warn("Could not unregister classloader for {}", provider.meta.name, it) }
            runCatching { loader.close() }
                .onFailure { logger.warn("Could not close classloader for {}", provider.meta.name, it) }
        }
    }

    private suspend fun dropUnresolvable(phase: DependencyPhase) {
        val graph = registry.visibilityGraph(phase)
        registry.active.forEach { provider ->
            val missing = graph.missingRequired(provider.meta)
            if (missing.isNotEmpty()) {
                logger.error(
                    "Could not load '{}': missing required {} dependencies {}",
                    provider.meta.name, phase.name.lowercase(), missing,
                )
                // ADR-0008: a plugin disabled during bootstrap still gets its classloader
                // closed. Discarding these would hold the jar open for the life of the
                // server — on Windows that locks the file, so an operator cannot even
                // replace the offending plugin without a restart.
                registry.disable(provider, "missing required dependencies $missing")
                    .forEach { disabled -> teardownQuietly(disabled) }
            }
        }
    }

    private suspend fun teardownQuietly(provider: PluginProvider) {
        try {
            teardown(provider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.error("Teardown of {} failed", provider.meta.name, e)
        }
    }

    private fun refreshGroups(phase: DependencyPhase) {
        val graph = registry.visibilityGraph(phase)
        registry.active.forEach { it.classLoader?.refreshGroup(storage, graph) }
    }

    private suspend fun runBootstrapPhase() {
        engine.runPhase("bootstrap", phase = DependencyPhase.BOOTSTRAP) { provider ->
            val className = provider.meta.bootstrapperClass ?: return@runPhase
            val loader = provider.classLoader ?: return@runPhase

            val instance = loader.loadClass(className)
                .getDeclaredConstructor()
                .apply { isAccessible = true }
                .newInstance() as MistraBootstrap

            provider.bootstrap = instance
            instance.bootstrap(bootstrapContext(provider))
            provider.state = PluginState.BOOTSTRAPPED
        }
    }

    private suspend fun constructPlugins() {
        engine.runPhase("construct") { provider ->
            val loader = provider.classLoader ?: return@runPhase

            val instance = provider.bootstrap?.createPlugin(bootstrapContext(provider))
                ?: loader.loadClass(provider.meta.mainClass)
                    .getDeclaredConstructor()
                    .apply { isAccessible = true }
                    .newInstance() as MistraPlugin

            val events = PluginEventRegistryImpl(provider.meta.name)
            events.attach(MinecraftServer.getGlobalEventHandler())

            val job = SupervisorJob(rootJob)
            provider.events = events
            provider.job = job
            provider.plugin = instance
            instance.initContext(pluginContext(provider, events, job))
            provider.state = PluginState.CONSTRUCTED
        }
    }

    private fun bootstrapContext(provider: PluginProvider) = object : BootstrapContext {
        override val meta: PluginMeta = provider.meta
        override val dataDirectory: Path = provider.dataDirectory
        override val logger: ComponentLogger = loggerFor(provider.meta)
        override val serverConfig: ServerConfigView = config
    }

    private fun pluginContext(
        provider: PluginProvider,
        registryImpl: PluginEventRegistryImpl,
        job: kotlinx.coroutines.CompletableJob,
    ) = object : PluginContext {
        override val meta: PluginMeta = provider.meta
        override val dataDirectory: Path = provider.dataDirectory
        override val logger: ComponentLogger = loggerFor(provider.meta)
        override val events: PluginEventRegistry = registryImpl
        override val coroutineContext: CoroutineContext =
            job +
                MistraDispatchers.Tick +
                CoroutineName(provider.meta.name) +
                CoroutineExceptionHandler { _, t ->
                    loggerFor(provider.meta).error("Unhandled coroutine exception", t)
                }
    }

    private fun loggerFor(meta: PluginMeta): ComponentLogger =
        ComponentLogger.logger(meta.loggerPrefix ?: meta.name)

    private fun buildAuth(): Auth = when (config.auth.mode) {
        "online" -> Auth.Online()
        "velocity" -> Auth.Velocity(config.auth.secret)
        "bungee" -> Auth.Bungee()
        else -> Auth.Offline()
    }

    private companion object {
        const val SCOPE_JOIN_TIMEOUT_MS = 5_000L
    }
}
