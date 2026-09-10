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
    // logless. Scoped to just this one path — a task-wide
    // `duplicatesStrategy = DuplicatesStrategy.INCLUDE` also silences the warning, but it
    // makes Shadow write every OTHER duplicated, untransformed path (e.g.
    // META-INF/sisu/javax.inject.Named, which the bundled Maven resolver's Sisu DI actually
    // reads) into the jar as multiple ambiguous zip entries instead of one.
    transform<Log4j2PluginsCacheFileTransformer>()
    filesMatching("META-INF/org/apache/logging/log4j/core/config/plugins/Log4j2Plugins.dat") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
    manifest { attributes("Main-Class" to "dev.slne.mistra.server.MainKt", "Multi-Release" to "true") }
}
