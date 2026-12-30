// :core — pure Kotlin/JVM module (AGENTS.md §2).
// Cross-cutting utilities with no Android dependency. No Android plugin.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Align the Java compile target with the Kotlin jvmTarget below; without this
// javac defaults to the daemon JDK (27 here) and Gradle fails target validation.
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.truth)
}
