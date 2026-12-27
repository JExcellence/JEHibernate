plugins {
    `java-library`
    id("com.vanniktech.maven.publish") version "0.37.0" apply false
}

allprojects {
    group = "de.jexcellence.hibernate"
    version = "4.3.0"
}

// ── Shared configuration for every JEHibernate module ───────────────────────
subprojects {
    // The BOM is a java-platform module (no sources); it must not get the java-library plugin or the
    // Java toolchain/compile/test wiring below, which would conflict with java-platform.
    if (name == "jehibernate-bom") {
        return@subprojects
    }

    apply(plugin = "java-library")

    // Repositories are declared centrally in settings.gradle.kts
    // (dependencyResolutionManagement) so the Paper repo reaches jehibernate-plugin.

    extensions.configure<JavaPluginExtension> {
        toolchain {
            // Build with a modern JDK …
            languageVersion.set(JavaLanguageVersion.of(25))
        }
        // Sources/Javadoc jars are produced by the com.vanniktech.maven.publish plugin for
        // publishable modules; don't also declare them here or the outputs collide.
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        // … but emit Java 17 bytecode so Spigot/Paper runtimes (Java 21) and
        // generic Java 17+ backends can all consume the library.
        options.release.set(17)
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // -PtestJava=17 runs the suite on an older runtime, to check the bytecode baseline for real.
        providers.gradleProperty("testJava").orNull?.let { version ->
            javaLauncher.set(project.extensions.getByType<JavaToolchainService>().launcherFor {
                languageVersion.set(JavaLanguageVersion.of(version))
            })
        }
        testLogging {
            events("passed", "skipped", "failed")
            showStandardStreams = true
        }
    }

    tasks.withType<Javadoc>().configureEach {
        (options as org.gradle.external.javadoc.StandardJavadocDocletOptions)
            .addStringOption("Xdoclint:none", "-quiet")
        options.encoding = "UTF-8"
    }
}
