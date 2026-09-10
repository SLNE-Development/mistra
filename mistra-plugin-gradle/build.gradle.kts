plugins {
    `java-gradle-plugin`
    `maven-publish`
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    implementation(libs.configurate.yaml)
    compileOnly(gradleKotlinDsl())

    testImplementation(libs.junit.jupiter)
    testImplementation(gradleTestKit())
    testImplementation(kotlin("test"))
    testRuntimeOnly(libs.junit.launcher)
}

gradlePlugin {
    plugins.create("mistraPluginYml") {
        id = "dev.slne.mistra.plugin-yml"
        implementationClass = "dev.slne.mistra.gradle.MistraPluginYmlPlugin"
        displayName = "mistra plugin descriptor generator"
        description = "Generates mistra-plugin.yml from the Gradle build. See ADR-0003."
    }
}

// `java-gradle-plugin` together with `maven-publish` already creates the
// `pluginMaven` publication and the `dev.slne.mistra.plugin-yml.gradle.plugin`
// marker. Declaring another publication here would publish the module twice.
