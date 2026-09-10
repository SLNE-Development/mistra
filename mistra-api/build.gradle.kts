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

// ADR-0016. The reference dump lives at api/mistra-api.api and is committed.
// checkKotlinAbi is registered as a dependency of `check`, so `./gradlew build`
// validates the ABI. `abiValidation()` with no argument is what enables it —
// the older `abiValidation { enabled.set(true) }` form is deprecated and removed.
@OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
kotlin { abiValidation() }
