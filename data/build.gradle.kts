// :data — Android library module (AGENTS.md §2).
// Home of the sherpa-onnx inference adapter, model download/verification,
// and Room/DataStore persistence. Implements :domain interfaces; no ONNX or
// sherpa-onnx types leak to outer layers.
//
// sherpa-onnx is NOT published on Maven Central (verified during T1: the
// com.k2-fsa group does not exist there). The official distribution is the
// GitHub release AAR. Because :data is itself an AAR producer, AGP forbids
// direct local .aar file dependencies here, so the release AAR is fetched by
// the downloadSherpaOnnxAar task below into a gitignored local Maven repo
// (sherpa-local-m2/ at the repo root, declared in settings.gradle.kts) and
// consumed as a normal Maven coordinate. The download is SHA-256-verified
// against the pinned digest and the build fails on mismatch.
//
// Variant choice: the plain sherpa-onnx AAR does not bundle onnxruntime — its
// JNI requires com.microsoft.onnxruntime at runtime, which is outside the
// allowed dependency set. The static-link variant has onnxruntime statically
// linked into libsherpa-onnx-jni.so, and its classes.jar references no
// com.microsoft.onnxruntime types, so it is fully self-contained.
//
// Explicit imports: inside a Kotlin DSL script the bare name `java` resolves
// to the java plugin extension, not to the `java.*` package.
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

// Pinned sherpa-onnx release asset (github.com/k2-fsa/sherpa-onnx, tag v2.0.4).
// Digest pinned from the release metadata and re-verified against the actual
// downloaded bytes — never accepted blindly from the download stream
// (AGENTS.md §5 digest-pinning rule).
private val SHERPA_ONNX_AAR_ASSET = "sherpa-onnx-static-link-onnxruntime-2.0.4.aar"
private val SHERPA_ONNX_SHA256 = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
private val SHERPA_CONNECT_TIMEOUT_SECONDS = 30
private val SHERPA_READ_TIMEOUT_SECONDS = 300
private val SHERPA_HASH_BUFFER_BYTES = 8192

// Local-only Maven coordinates for the fetched release AAR. This GAV is not
// published anywhere; it mirrors the coordinates task T1 originally specified
// (com.k2-fsa.sherpa:onnx-android) so the dependency line matches the spec.
private val SHERPA_MAVEN_GROUP = "com.k2-fsa.sherpa"
private val SHERPA_MAVEN_GROUP_PATH = "com/k2-fsa/sherpa/onnx-android"
private val SHERPA_MAVEN_ARTIFACT = "onnx-android"

/** Streaming SHA-256 hex digest of [file]. */
private fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(SHERPA_HASH_BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
}

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.stt.data"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()

    defaultConfig {
        minSdk =
            libs.versions.minSdk
                .get()
                .toInt()
    }
}

val sherpaVersion = libs.versions.sherpaOnnx.get()
val sherpaArtifactDir =
    rootProject.projectDir
        .resolve("sherpa-local-m2/$SHERPA_MAVEN_GROUP_PATH/$sherpaVersion")
val sherpaAarFile = sherpaArtifactDir.toPath().resolve("$SHERPA_MAVEN_ARTIFACT-$sherpaVersion.aar").toFile()
val sherpaPomFile = sherpaArtifactDir.toPath().resolve("$SHERPA_MAVEN_ARTIFACT-$sherpaVersion.pom").toFile()
val sherpaAarUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/$SHERPA_ONNX_AAR_ASSET"

val downloadSherpaOnnxAar =
    tasks.register("downloadSherpaOnnxAar") {
        description =
            "Fetches the pinned sherpa-onnx release AAR into the local Maven " +
            "cache and verifies its SHA-256 digest."
        outputs.file(sherpaAarFile)
        outputs.file(sherpaPomFile)
        doLast {
            // Re-fetch when absent or when the cached bytes no longer match
            // the pinned digest (self-healing against corruption/tampering).
            val needsFetch =
                !sherpaAarFile.exists() ||
                    !sherpaPomFile.exists() ||
                    sha256Hex(sherpaAarFile) != SHERPA_ONNX_SHA256
            if (needsFetch) {
                sherpaArtifactDir.mkdirs()
                val stagingFile =
                    sherpaArtifactDir
                        .toPath()
                        .resolve("$SHERPA_MAVEN_ARTIFACT-$sherpaVersion.aar.download")
                        .toFile()
                val connection =
                    URI(sherpaAarUrl)
                        .toURL()
                        .openConnection() as HttpURLConnection
                connection.connectTimeout = SHERPA_CONNECT_TIMEOUT_SECONDS * 1000
                connection.readTimeout = SHERPA_READ_TIMEOUT_SECONDS * 1000
                try {
                    connection.inputStream.use { input ->
                        stagingFile.outputStream().use { output -> input.copyTo(output) }
                    }
                } finally {
                    connection.disconnect()
                }
                val downloadedSha256 = sha256Hex(stagingFile)
                check(downloadedSha256 == SHERPA_ONNX_SHA256) {
                    "sherpa-onnx AAR SHA-256 mismatch: expected " +
                        "$SHERPA_ONNX_SHA256 but was $downloadedSha256"
                }
                Files.move(
                    stagingFile.toPath(),
                    sherpaAarFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
                sherpaPomFile.writeText(
                    """
                    |<?xml version="1.0" encoding="UTF-8"?>
                    |<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
                    |  <modelVersion>4.0.0</modelVersion>
                    |  <groupId>$SHERPA_MAVEN_GROUP</groupId>
                    |  <artifactId>$SHERPA_MAVEN_ARTIFACT</artifactId>
                    |  <version>$sherpaVersion</version>
                    |  <packaging>aar</packaging>
                    |  <description>Local cache of the official sherpa-onnx v$sherpaVersion GitHub release AAR (static-link variant). Fetched and SHA-256-verified by :data:downloadSherpaOnnxAar.</description>
                    |</project>
                    """.trimMargin(),
                )
            }
            // Final verification of the bytes that will actually be consumed.
            val actualSha256 = sha256Hex(sherpaAarFile)
            check(actualSha256 == SHERPA_ONNX_SHA256) {
                "sherpa-onnx AAR SHA-256 mismatch: expected " +
                    "$SHERPA_ONNX_SHA256 but was $actualSha256"
            }
        }
    }

// Fetch before anything consumes :data's dependencies: AGP resolves
// configurations during variant task execution, all of which run after
// preBuild.
tasks.named("preBuild") {
    dependsOn(downloadSherpaOnnxAar)
}

dependencies {
    // :app consumes :domain types through :data (AGENTS.md §2 dependency rule).
    api(project(":domain"))
    api(project(":core"))

    implementation(libs.kotlinx.coroutines.android)

    // sherpa-onnx runtime (static-link variant) from the fetched local Maven
    // cache. implementation (not api): sherpa types must not leak past :data
    // (AGENTS.md §2 — the T4 adapter wraps them behind domain interfaces).
    implementation("$SHERPA_MAVEN_GROUP:$SHERPA_MAVEN_ARTIFACT:$sherpaVersion")

    // Hilt wiring scaffolding only; real bindings arrive with T3/T4.
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    // WorkManager-driven model download (task T3, AGENTS.md §5): resume,
    // exponential backoff, observable progress. No androidx.hilt:hilt-work:
    // the download Worker is wired manually — WorkManager's default factory
    // constructs it via its (Context, WorkerParameters) constructor and it
    // reaches the Hilt graph through dagger.hilt.android.EntryPointAccessors
    // (verified present in hilt-android 2.61). hilt-work would add a
    // dependency AND require a Configuration.Provider registration in the
    // application class; the manual path is strictly smaller and compiles
    // with the existing graph.
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
