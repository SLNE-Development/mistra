package dev.slne.mistra.gradle

/**
 * The build-time counterpart of the server's `InvalidDescriptorException`.
 * Extends RuntimeException so Gradle reports it as a task failure.
 */
class InvalidPluginDescriptionException(message: String) : RuntimeException(message)
