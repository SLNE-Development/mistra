package dev.slne.mistra.server.descriptor

import dev.slne.mistra.api.plugin.PluginMeta
import org.spongepowered.configurate.kotlin.objectMapperFactory
import org.spongepowered.configurate.yaml.YamlConfigurationLoader
import java.nio.file.Path
import java.util.jar.JarFile

object DescriptorLoader {

    const val DESCRIPTOR_NAME = "mistra-plugin.yml"

    fun load(jar: JarFile, source: Path): PluginMeta = jar.use {
        val entry = jar.getJarEntry(DESCRIPTOR_NAME)
            ?: throw InvalidDescriptorException("$source contains no $DESCRIPTOR_NAME")

        val descriptor = try {
            jar.getInputStream(entry).bufferedReader().use { reader ->
                val loader = YamlConfigurationLoader.builder()
                    .defaultOptions { options ->
                        options.serializers { it.registerAnnotatedObjects(objectMapperFactory()) }
                    }
                    .source { reader }
                    .build()
                loader.load().get(PluginDescriptor::class.java)
            }
        } catch (e: InvalidDescriptorException) {
            throw e
        } catch (e: Exception) {
            throw InvalidDescriptorException("could not parse $DESCRIPTOR_NAME in $source: ${e.message}")
        } ?: throw InvalidDescriptorException("$DESCRIPTOR_NAME in $source is empty")

        descriptor.validate()
        descriptor
    }
}
