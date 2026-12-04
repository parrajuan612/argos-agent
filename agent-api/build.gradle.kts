plugins {
    alias(libs.plugins.android.library)
}

// Contrato AIDL agente ↔ app Argos (SDD §9.5). Se publica como AAR para la app Argos.
android {
    namespace = "co.intact.argos.agent.api"
    compileSdk {
        version = release(37)
    }
    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures {
        aidl = true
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
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
