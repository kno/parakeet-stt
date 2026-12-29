// Root build script: plugins are declared here with `apply false` so every
// module can apply them without repeating versions (versions live in
// gradle/libs.versions.toml).
//
// AGP 9 built-in Kotlin defaults to KGP 2.5.0 (Kotlin metadata 2.5.0), but
// Hilt 2.61 — the latest release — only reads Kotlin metadata up to 2.4.0.
// Pin KGP and KSP strictly to the newest metadata-compatible versions per the
// AGP 9 "Specify a KGP version" guidance (buildscript + strict version).
// The catalog's `kotlin`/`ksp` versions must match the strict pins below.
buildscript {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin") {
            version { strictly("2.4.21") }
        }
        classpath("com.google.devtools.ksp:symbol-processing-gradle-plugin") {
            version { strictly("2.3.16") }
        }
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}
