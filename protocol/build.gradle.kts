plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Formatos y criptografía compartidos por agent, mock-server y tools/cli:
// política (§9.1), token de desbloqueo QR (§6.2) y código HMAC (§6.3). JVM puro, sin Android.
kotlin {
    jvmToolchain(17)
}

dependencies {
    api(libs.kotlinx.serialization.json)
    // Ed25519 desde API 29: java.security solo lo trae en Android 13+.
    implementation(libs.bouncycastle.prov)

    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
}
