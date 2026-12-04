plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.ktlint) apply false
}

// ktlint en todos los módulos con Kotlin (SDD §0.4: Kotlin en todo).
subprojects {
    if (path == ":tools") return@subprojects
    apply(plugin = "org.jlleitschuh.gradle.ktlint")
}
