plugins {
    `java-library`
    `maven-publish`
    alias(libs.plugins.kotlin.jvm)
}

java { withSourcesJar() }

dependencies {
    // ADR-0002: the API module exposes these types without bundling them.
    compileOnlyApi(libs.minestom)
    compileOnlyApi(libs.coroutines.core)
    compileOnlyApi(libs.adventure.logger)
    compileOnlyApi(libs.bundles.resolver)
}

publishing {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}
