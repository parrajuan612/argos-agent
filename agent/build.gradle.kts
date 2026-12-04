import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
}

// SHA-256 (hex en mayúsculas) del certificado de la primera entrada de un keystore.
fun certSha256(
    store: File,
    password: String,
): String {
    val keyStore = KeyStore.getInstance(store, password.toCharArray())
    val cert = keyStore.getCertificate(keyStore.aliases().nextElement()) as X509Certificate
    return MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02X".format(it) }
}

// Keystore debug estándar de Android. Si no existe (runner de CI recién creado), se crea igual que lo haría AGP.
fun debugKeystore(): File {
    val file = File(System.getProperty("user.home"), ".android/debug.keystore")
    if (!file.exists()) {
        file.parentFile.mkdirs()
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val process =
            ProcessBuilder(
                keytool,
                "-genkeypair",
                "-keystore",
                file.path,
                "-storepass",
                "android",
                "-keypass",
                "android",
                "-alias",
                "androiddebugkey",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "10000",
                "-dname",
                "CN=Android Debug,O=Android,C=US",
            ).inheritIO().start()
        check(process.waitFor() == 0) { "No se pudo crear ${file.path}" }
    }
    return file
}

// trustedCallers de F1 (SDD §9.5). En F4 lo reemplaza la política firmada.
// Formato: "paquete=SHA256|SHA256;paquete2=SHA256".
// - debug: la app de prueba firmada con la llave debug. La variante "untrusted" se lista con el MISMO
//   hash para que su rechazo demuestre la verificación del certificado y no solo la del paquete.
// - release: viene de la variable de entorno ARGOS_TRUSTED_CALLERS; vacía = nadie autorizado.
val debugTrustedCallers: String by lazy {
    val sha = certSha256(debugKeystore(), "android")
    "co.intact.argos.testclient=$sha;co.intact.argos.testclient.untrusted=$sha"
}
val releaseTrustedCallers: String = System.getenv("ARGOS_TRUSTED_CALLERS").orEmpty()

// Firma de release: solo desde variables de entorno (CI las llena desde secretos). Nunca llaves en el repo (§11).
val releaseKeystorePath: String? = System.getenv("AGENT_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

android {
    namespace = "co.intact.argos.agent"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "co.intact.argos.agent"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = System.getenv("AGENT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AGENT_KEY_ALIAS")
                keyPassword = System.getenv("AGENT_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "TRUSTED_CALLERS", "\"$debugTrustedCallers\"")
        }
        release {
            buildConfigField("String", "TRUSTED_CALLERS", "\"$releaseTrustedCallers\"")
            optimization {
                enable = false
            }
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkDependencies = true
        // Avisos de "hay versión más nueva": se actualizan a propósito, no rompen el CI.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":agent-api"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.kotlinx.coroutines.android)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
