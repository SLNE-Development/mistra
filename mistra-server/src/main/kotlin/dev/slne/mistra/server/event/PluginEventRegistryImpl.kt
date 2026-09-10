package dev.slne.mistra.server.event

import dev.slne.mistra.api.event.EventRegistrar
import dev.slne.mistra.api.event.PluginEventRegistry
import net.minestom.server.event.Event
import net.minestom.server.event.EventListener
import net.minestom.server.event.EventNode
import java.util.function.Consumer

/**
 * One node per plugin. ADR-0010: EventNode.removeChild detaches the whole
 * subtree, so [detach] is complete teardown with no listener bookkeeping.
 */
class PluginEventRegistryImpl(pluginName: String) : PluginEventRegistry {

    override val node: EventNode<Event> = EventNode.all("mistra:$pluginName")

    override fun <T : Event> listen(type: Class<T>, listener: Consumer<T>): EventListener<T> {
        val eventListener = EventListener.of(type, listener)
        node.addListener(eventListener)
        return eventListener
    }

    override fun <T : Event> listen(listener: EventListener<T>): EventListener<T> {
        node.addListener(listener)
        return listener
    }

    override fun register(registrar: EventRegistrar) = registrar.register(node)

    fun attach(parent: EventNode<Event>) = parent.addChild(node)

    fun detach(parent: EventNode<Event>) = parent.removeChild(node)
}
