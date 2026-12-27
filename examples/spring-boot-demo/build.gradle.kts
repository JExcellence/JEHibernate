plugins {
    application
}

dependencies {
    implementation(project(":jehibernate-spring-boot"))
    implementation(libs.spring.boot.starter.jdbc)
    runtimeOnly(libs.flyway.core)
    runtimeOnly(libs.h2)

    testImplementation(libs.spring.boot.starter.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass = "com.example.demo.DemoApplication"
}
