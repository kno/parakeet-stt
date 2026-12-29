// :domain — pure Kotlin/JVM module (AGENTS.md §2).
// No Android plugin, no sherpa-onnx, no Room, no network: only entities,
// use cases, and repository interfaces. 100% unit-testable with fakes.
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
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
