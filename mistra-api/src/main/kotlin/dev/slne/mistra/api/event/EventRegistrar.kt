package dev.slne.mistra.api.event

import net.minestom.server.event.Event
import net.minestom.server.event.EventNode

/**
 * A unit of listener registration a plugin can keep out of its lifecycle hooks.
 * Convention borrowed from surf-minestom-lobby. ADR-0010.
 */
fun interface EventRegistrar {
    fun register(node: EventNode<Event>)
}
