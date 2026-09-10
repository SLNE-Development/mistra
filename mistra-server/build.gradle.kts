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
    manifest { attributes("Main-Class" to "dev.slne.mistra.server.MainKt", "Multi-Release" to "true") }
}
