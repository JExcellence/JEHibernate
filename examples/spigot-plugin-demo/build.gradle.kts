plugins {
    id("com.gradleup.shadow") version "9.4.1"
}

// Paper 1.21 requires Java 21.
tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
}

dependencies {
    implementation(project(":jehibernate-plugin"))
    // The driver for the database.type in hibernate.properties.
    runtimeOnly(libs.h2)
    compileOnly(libs.paper.api)

    testImplementation(project(":jehibernate-testing"))
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.slf4j.simple)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// JEHibernate finds entities and repositories only if they are in the same jar, so it has to be bundled.
tasks.shadowJar {
    archiveClassifier.set("")
    archiveBaseName.set("DemoPlugin")
    mergeServiceFiles()
    // Service files must reach the merge step instead of being dropped as duplicates.
    filesMatching("META-INF/services/**") {
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
    dependencies {
        // Paper provides SLF4J.
        exclude(dependency("org.slf4j:.*"))
    }
}
