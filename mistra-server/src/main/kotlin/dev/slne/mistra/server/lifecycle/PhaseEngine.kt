package dev.slne.mistra.server.lifecycle

import dev.slne.mistra.api.plugin.DependencyPhase
import dev.slne.mistra.server.discovery.PluginProvider
import dev.slne.mistra.server.discovery.PluginState
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

/**
 * Runs one hook across every active plugin. ADR-0006: phase-major with a barrier
 * per hook, sequential in dependency order (reverse for onStop).
 *
 * ADR-0008: a start-side failure disables the plugin and its dependents
 * immediately, so a dependent never enters the current hook — its turn simply
 * never comes.
 */
class PhaseEngine(
    private val registry: PluginRegistry,
    /** Releases a disabled plugin's resources. See ADR-0008's teardown table. */
    private val teardown: suspend (PluginProvider) -> Unit,
) {

    private val logger = LoggerFactory.getLogger(PhaseEngine::class.java)

    suspend fun runPhase(
        name: String,
        phase: DependencyPhase = DependencyPhase.PLUGIN,
        reversed: Boolean = false,
        /** true for onStop: log and keep going, never cascade. ADR-0008. */
        continueOnFailure: Boolean = false,
        action: suspend (PluginProvider) -> Unit,
    ): List<Throwable> {
        val order = registry.resolve(phase).let { if (reversed) it.asReversed() else it }
        val failures = mutableListOf<Throwable>()

        for (provider in order) {
            // Re-check: an earlier failure in THIS phase may have disabled it.
            if (provider.state == PluginState.DISABLED) continue

            try {
                action(provider)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failures += e
                logger.error("{} failed {}", provider.meta.name, name, e)

                if (continueOnFailure) continue

                registry.disable(provider, "failed $name").forEach { disabled ->
                    runTeardownQuietly(disabled)
                }
            }
        }

        return failures
    }

    private suspend fun runTeardownQuietly(provider: PluginProvider) {
        try {
            teardown(provider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger.error("Teardown of {} failed", provider.meta.name, e)
        }
    }
}
