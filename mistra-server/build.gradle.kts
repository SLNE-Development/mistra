import com.github.jengelman.gradle.plugins.shadow.transformers.Log4j2PluginsCacheFileTransformer

plugins {
    application
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.shadow)
}

dependencies {
    api(projects.mistraApi)
    implementation(libs.minestom)
    implementation(libs.coroutines.core)
    implementation(libs.configurate.yaml)
    implementation(libs.configurate.kotlin)
    implementation(libs.bundles.resolver)
    implementation(libs.guava)
    implementation(libs.bundles.log4j)
    implementation(libs.adventure.logger)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.coroutines.test)
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.launcher)
}

val testPlugins: Configuration = configurations.create("testPlugins") { isCanBeConsumed = false }

dependencies { testPlugins(project(path = ":test-plugins", configuration = "testPlugins")) }

tasks.test {
    val pluginDir = testPlugins
    inputs.files(pluginDir)
    doFirst { systemProperty("mistra.test.plugins", pluginDir.singleFile.absolutePath) }
}

application { mainClass = "dev.slne.mistra.server.MainKt" }

tasks.shadowJar {
    archiveFileName = "mistra.jar"
    mergeServiceFiles()
    // mergeServiceFiles() only merges text META-INF/services files. Log4j2's
    // @Plugin registry (e.g. every ConfigurationFactory, and terminalconsoleappender's
    // TerminalConsole appender) lives in a separate BINARY cache at
    // META-INF/org/apache/logging/log4j/core/config/plugins/Log4j2Plugins.dat. Without
    // this transformer, a naive shade keeps only one dependency's cache and silently
    // drops the rest — Log4j2 then finds zero ConfigurationFactory plugins and can never
    // load any configuration, bundled or external, leaving the shipped jar effectively
    // logless. DuplicatesStrategy must be INCLUDE so every dependency's copy actually
    // reaches the transformer instead of being dropped before it runs (per Shadow's own
    // docs at gradleup.com/shadow/configuration/merging).
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    transform<Log4j2PluginsCacheFileTransformer>()
    manifest { attributes("Main-Class" to "dev.slne.mistra.server.MainKt", "Multi-Release" to "true") }
}
