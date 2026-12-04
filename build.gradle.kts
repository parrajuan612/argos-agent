plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ktlint) apply false
}

// ktlint en todos los módulos con Kotlin (SDD §0.4: Kotlin en todo).
subprojects {
    if (path == ":tools") return@subprojects
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
}

// Llave debug ÚNICA y explícita (agente + testclient). No se deja a AGP elegirla: su ubicación depende de
// variables de entorno (ANDROID_USER_HOME, etc.) que cambian entre pasos del CI, y entonces el agente quedaba
// firmado con otra llave distinta a la del hash de BuildConfig.TRUSTED_CALLERS y no se podía reinstalar.
val debugKeystoreFile: File by extra(
    File(System.getProperty("user.home"), ".android/debug.keystore").also { file ->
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
    },
)
