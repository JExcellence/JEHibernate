pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenLocal()
        mavenCentral()
        google()
    }
}

// Lets Gradle auto-provision the Java 25 toolchain (e.g. on CI where only the Gradle-running JDK
// is installed), so the build isn't tied to a locally present JDK 25.
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        mavenLocal()
        mavenCentral()
        google()
        // Paper API (jehibernate-plugin, compileOnly)
        maven("https://repo.papermc.io/repository/maven-public/")
    }
}

rootProject.name = "JEHibernate"

include("jehibernate-bom")
include("jehibernate-core")
include("jehibernate-spring-boot")
include("jehibernate-plugin")
include("jehibernate-testing")

// Runnable examples: built and tested with the library, never published.
for (example in listOf("standalone-demo", "spigot-plugin-demo", "spring-boot-demo")) {
    include(example)
    project(":$example").projectDir = file("examples/$example")
}
