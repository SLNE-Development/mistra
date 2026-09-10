plugins {
    alias(libs.plugins.kotlin.jvm) apply false
}

val snapshot = (findProperty("snapshot") as String).toBooleanStrict()

group = findProperty("group") as String
version = findProperty("version") as String + if (snapshot) "-SNAPSHOT" else ""

subprojects {
    // Gradle does NOT inherit `version` from the parent, and derives `group` from
    // the root project's *name* rather than its group. Without these two lines
    // mistra-api publishes as `mistra:mistra-api:unspecified`.
    group = rootProject.group
    version = rootProject.version

    repositories { mavenCentral() }

    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension> {
            jvmToolchain(25)
        }
    }

    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories {
                maven("https://reposilite.slne.dev/releases/") {
                    name = "slne-repository-releases"
                    credentials {
                        username = System.getenv("SLNE_RELEASES_REPO_USERNAME")
                        password = System.getenv("SLNE_RELEASES_REPO_PASSWORD")
                    }
                }
            }
        }
    }

    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}
