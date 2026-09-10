package dev.slne.mistra.api.event

import net.minestom.server.event.Event
import net.minestom.server.event.EventListener
import net.minestom.server.event.EventNode
import java.util.function.Consumer

/**
 * One EventNode per plugin, attached under the global handler. Detaching that
 * single node unregisters everything the plugin ever registered. ADR-0010.
 *
 * Listeners are plain, blocking Minestom listeners. For async work call
 * `launch { }` inside the listener — that keeps the fire-and-forget semantics at
 * the call site, and avoids the trap where a suspending listener's
 * `isCancelled = true` silently does nothing.
 */
interface PluginEventRegistry {
    val node: EventNode<Event>

    fun <T : Event> listen(type: Class<T>, listener: Consumer<T>): EventListener<T>
    fun <T : Event> listen(listener: EventListener<T>): EventListener<T>
    fun register(registrar: EventRegistrar)
}

inline fun <reified T : Event> PluginEventRegistry.listen(
    noinline handler: (T) -> Unit,
): EventListener<T> = listen(T::class.java, handler)
