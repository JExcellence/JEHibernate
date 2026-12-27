plugins {
    application
}

dependencies {
    implementation(project(":jehibernate-core"))
    implementation(libs.hibernate.envers)
    implementation(libs.slf4j.api)
    runtimeOnly(libs.h2)
    runtimeOnly(libs.slf4j.simple)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// ./gradlew :standalone-demo:run -Pexample=queries.QueryExample
application {
    mainClass = providers.gradleProperty("example").orElse("quickstart.QuickStart").map { "com.example.$it" }
}
