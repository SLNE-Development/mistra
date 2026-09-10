plugins { `java-library` }

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

val fixtures = listOf("alpha", "beta", "gamma")

sourceSets {
    fixtures.forEach { name -> create(name) }
}

// Beta compiles against Alpha's classes but must NOT bundle them — that is the
// whole point of the isolation test.
dependencies { "betaCompileOnly"(sourceSets["alpha"].output) }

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
