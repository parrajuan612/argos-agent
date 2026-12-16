plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

// CLI de administración (SDD §2, §10). F1: esqueleto con `ping`; los comandos llegan en F2–F5.
kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("co.intact.argos.cli.MainKt")
    applicationName = "argos-cli"
}

dependencies {
    implementation(project(":protocol"))
    implementation(libs.zxing.core)
    implementation(libs.clikt)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)

    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
}
