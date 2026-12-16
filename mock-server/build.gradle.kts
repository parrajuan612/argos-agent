plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

// Mock del contrato del agente (SDD §10). F1: rutas declaradas con 501; la lógica llega en F3–F5.
kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("co.intact.argos.mock.MainKt")
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.logback.classic)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
}
