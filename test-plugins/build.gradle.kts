plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
}

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
kotlin { jvmToolchain(25) }

val fixtures = listOf("alpha", "beta", "gamma", "delta")

sourceSets {
    fixtures.forEach { name -> create(name) }
}

// Beta compiles against Alpha's classes but must NOT bundle them — that is the
// whole point of the isolation test.
// Delta is Kotlin and gets the API + coroutines on its compile classpath only —
// it must not bundle them (ADR-0004): it picks up the Kotlin stdlib, and these,
// from the app classloader at runtime.
dependencies {
    "betaCompileOnly"(sourceSets["alpha"].output)
    "deltaCompileOnly"(projects.mistraApi)
    "deltaCompileOnly"(libs.coroutines.core)
}

val fixtureJars = fixtures.map { name ->
    tasks.register<Jar>("${name}Jar") {
        archiveFileName = "$name.jar"
        destinationDirectory = layout.buildDirectory.dir("test-plugins")
        from(sourceSets[name].output)
    }
}

val assembleFixtures = tasks.register("assembleFixtures") {
    dependsOn(fixtureJars)
    outputs.dir(layout.buildDirectory.dir("test-plugins"))
}

configurations.consumable("testPlugins") {
    outgoing.artifact(layout.buildDirectory.dir("test-plugins")) { builtBy(assembleFixtures) }
}
