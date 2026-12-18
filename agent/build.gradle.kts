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

// Llave debug compartida (ver build.gradle.kts de la raíz).
val debugKeystoreFile: File by rootProject.extra

// trustedCallers de F1 (SDD §9.5). En F4 lo reemplaza la política firmada.
// Formato: "paquete=SHA256|SHA256;paquete2=SHA256".
// - debug: la app de prueba firmada con la llave debug. La variante "untrusted" se lista con el MISMO
//   hash para que su rechazo demuestre la verificación del certificado y no solo la del paquete.
// - release: viene de la variable de entorno ARGOS_TRUSTED_CALLERS; vacía = nadie autorizado.
val debugTrustedCallers: String by lazy {
    val sha = certSha256(debugKeystoreFile, "android")
    // La app Argos demo (SCRUM-233) se firma con la llave de debug de la máquina de Alexis, distinta de la local.
    val argosDemoCert =
        "CC:A7:1B:4F:A8:70:07:0E:D9:E4:42:CA:13:89:AE:BF:00:AE:0F:96:EE:20:BA:3A:06:94:59:9A:36:14:56:2A"
    "co.intact.argos.testclient=$sha;co.intact.argos.testclient.untrusted=$sha;com.vault.argos.demo=$argosDemoCert"
}
// Pines de la llave pública del servidor (§9.4), "sha256/…,sha256/…": principal y respaldo.
val apiPins: String = System.getenv("ARGOS_API_PINS").orEmpty()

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
        // Las pruebas de actualización construyen una versión mayor: -PagentVersionCode=2
        versionCode = (providers.gradleProperty("agentVersionCode").orNull ?: "1").toInt()
        versionName = "0.1.0"
        manifestPlaceholders["agentTestOnly"] = providers.gradleProperty("agentTestOnly").orNull ?: "true"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = debugKeystoreFile
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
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
            // F2 (decisión 4-dic): en desarrollo el kiosco abre la app Argos demo y deja lanzar el testclient.
            buildConfigField("String", "HOME_PACKAGE", "\"com.vault.argos.demo\"")
            buildConfigField(
                "String",
                "DEV_EXTRA_PACKAGES",
                "\"co.intact.argos.testclient,co.intact.argos.testclient.untrusted\"",
            )
            // Nunca se desactiva la depuración USB en debug: es la vía de rescate de la pistola de pruebas.
            buildConfigField("boolean", "KEEP_USB_DEBUGGING", "true")
            buildConfigField("String", "API_PINS", "\"$apiPins\"")
            buildConfigField("boolean", "ALLOW_LOCAL_CLEARTEXT", "true")
        }
        release {
            buildConfigField("String", "TRUSTED_CALLERS", "\"$releaseTrustedCallers\"")
            buildConfigField("String", "HOME_PACKAGE", "\"com.vault.argos\"")
            buildConfigField("String", "DEV_EXTRA_PACKAGES", "\"\"")
            buildConfigField("boolean", "KEEP_USB_DEBUGGING", "false")
            buildConfigField("String", "API_PINS", "\"$apiPins\"")
            buildConfigField("boolean", "ALLOW_LOCAL_CLEARTEXT", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    implementation(project(":protocol"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.zxing.embedded)
    implementation(libs.androidx.work.runtime)
    implementation(libs.okhttp)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
