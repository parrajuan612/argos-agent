import java.io.File

plugins {
    alias(libs.plugins.android.application)
}

// App de prueba de F1 (SDD §13): llama getApiVersion() del agente.
// - trusted: firmada con la llave debug, que el agente debug lista en trustedCallers.
// - untrusted: firmada con una llave desechable que se genera en build/ (nunca se versiona).
val untrustedKeystore = layout.buildDirectory.file("untrusted-test.keystore")

val generateUntrustedKeystore by tasks.registering {
    val out = untrustedKeystore
    outputs.file(out)
    doLast {
        val file = out.get().asFile
        if (file.exists()) return@doLast
        file.parentFile.mkdirs()
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val process =
            ProcessBuilder(
                keytool,
                "-genkeypair",
                "-keystore",
                file.path,
                "-storepass",
                "untrusted",
                "-keypass",
                "untrusted",
                "-alias",
                "untrusted",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "365",
                "-dname",
                "CN=Argos Untrusted Test Client",
            ).inheritIO().start()
        check(process.waitFor() == 0) { "keytool falló" }
    }
}

android {
    namespace = "co.intact.argos.testclient"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "co.intact.argos.testclient"
        minSdk = 29
        targetSdk = 37
        // Las pruebas de actualización construyen una versión mayor: -PtestclientVersionCode=2
        versionCode = (providers.gradleProperty("testclientVersionCode").orNull ?: "1").toInt()
        versionName = "1.0"
    }

    signingConfigs {
        // Misma llave debug que el agente usa para calcular TRUSTED_CALLERS (ver build.gradle.kts de la raíz).
        getByName("debug") {
            storeFile = rootProject.extra["debugKeystoreFile"] as File
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("untrusted") {
            storeFile = untrustedKeystore.get().asFile
            storePassword = "untrusted"
            keyAlias = "untrusted"
            keyPassword = "untrusted"
        }
    }

    // La firma del build type tiene prioridad sobre la del flavor: se quita de debug y la elige cada flavor.
    buildTypes {
        debug {
            signingConfig = null
        }
    }

    flavorDimensions += "trust"
    productFlavors {
        create("trusted") {
            dimension = "trust"
            isDefault = true
            signingConfig = signingConfigs.getByName("debug")
        }
        create("untrusted") {
            dimension = "trust"
            applicationIdSuffix = ".untrusted"
            signingConfig = signingConfigs.getByName("untrusted")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        disable +=
            setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "MissingApplicationIcon")
    }
}

tasks.configureEach {
    if (name.startsWith("validateSigningUntrusted") || name.startsWith("packageUntrusted")) {
        dependsOn(generateUntrustedKeystore)
    }
}

dependencies {
    implementation(project(":agent-api"))
}
