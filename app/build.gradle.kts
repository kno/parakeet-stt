// :app — Android application module (AGENTS.md §2).
// Hosts the entry points, wires Hilt, and depends on :data, which brings
// :domain and :core transitively. UI never touches repositories directly.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.stt"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()

    defaultConfig {
        applicationId = "com.stt"
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    // AGENTS.md §1: inference and native libraries are tuned for ARM64;
    // other ABIs are best-effort, so only arm64-v8a is packaged.
    // AGP 9 new DSL: ABI filters live on variant dimensions (build types),
    // not on the top-level android block.
    buildTypes.configureEach {
        ndk {
            abiFilters += "arm64-v8a"
        }
    }
}

dependencies {
    implementation(project(":data")) // transitively provides :domain and :core

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    // Hilt wiring scaffolding; @HiltAndroidApp lives in SttApplication.
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // Task T5: Hilt → Compose ViewModel injection (hiltViewModel() for
    // @HiltViewModel ViewModels). Justification for this new dependency:
    // the spike's ViewModels need Hilt-injected use cases/ports; this is the
    // standard mechanism. Chosen over androidx.hilt:hilt-navigation-compose
    // because that pulls navigation-compose (2.9.x), which this spike does
    // not use — hilt-lifecycle-viewmodel-compose provides hiltViewModel()
    // alone. Version pinned to 1.3.0: 1.4.0 declares minCompileSdk=37
    // (verified via aar-metadata.properties) and fails AGP 9's dependency
    // check against android-36, mirroring the catalog's androidx pinning
    // rule. Not yet in gradle/libs.versions.toml because that file is
    // outside this task's edit surface — fold the entry into the catalog at
    // commit time.
    implementation("androidx.hilt:hilt-lifecycle-viewmodel-compose:1.3.0")

    testImplementation(libs.junit)
    testImplementation(libs.truth)
}
