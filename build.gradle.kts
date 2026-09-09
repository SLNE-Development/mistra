plugins {
    alias(libs.plugins.kotlin.jvm) apply false
}

group = "dev.slne.mistra"
version = "0.1.0-SNAPSHOT"

subprojects {
    repositories { mavenCentral() }

    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(25)
        }
    }

    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}
