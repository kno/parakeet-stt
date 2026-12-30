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
import org.gradle.api.logging.Logger
import org.xml.sax.SAXException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

// Pinned sherpa-onnx release asset (github.com/k2-fsa/sherpa-onnx, tag v2.0.4).
// Digest pinned from the release metadata and re-verified against the actual
// downloaded bytes — never accepted blindly from the download stream
// (AGENTS.md §5 digest-pinning rule).
private val SHERPA_ONNX_AAR_ASSET = "sherpa-onnx-static-link-onnxruntime-2.0.4.aar"
private val SHERPA_ONNX_SHA256 = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
private val SHERPA_CONNECT_TIMEOUT_SECONDS = 30
private val SHERPA_READ_TIMEOUT_SECONDS = 300
private val SHERPA_HASH_BUFFER_BYTES = 8192

// Fetch resilience (F1 R4-3): bounded retries with exponential backoff for
// transient failures (IO errors, HTTP 429/5xx). Digest mismatches are never
// retried — the release content is deterministic, so a mismatch is fatal.
private val SHERPA_FETCH_MAX_ATTEMPTS = 3
private val SHERPA_RETRY_INITIAL_BACKOFF_MILLIS = 2_000L
private val SHERPA_RETRY_BACKOFF_MULTIPLIER = 2
private val SHERPA_PROGRESS_LOG_INTERVAL_BYTES = 10L * 1024 * 1024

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

/**
 * True when [file] is a non-empty, well-formed XML POM. Existence alone is not
 * sufficient cache validity: a truncated or empty POM must count as invalid so
 * the self-heal path repairs it (F1 R4-1).
 */
private fun isValidSherpaPom(file: File): Boolean {
    if (!file.isFile || file.length() == 0L) return false
    return try {
        val factory = DocumentBuilderFactory.newInstance()
        // The cache file is local, but never resolve external entities.
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.newDocumentBuilder().parse(file)
        true
    } catch (e: SAXException) {
        false
    } catch (e: IOException) {
        false
    } catch (e: ParserConfigurationException) {
        false
    }
}

/**
 * Downloads [url] into [stagingFile] with explicit HTTP status inspection,
 * progress logging, and bounded retries with exponential backoff for transient
 * failures (F1 R4-3).
 */
private fun downloadSherpaAarWithRetry(
    url: String,
    stagingFile: File,
    logger: Logger,
) {
    var attempt = 1
    var backoffMillis = SHERPA_RETRY_INITIAL_BACKOFF_MILLIS
    while (true) {
        try {
            downloadSherpaAarOnce(url, stagingFile, logger)
            return
        } catch (failure: IOException) {
            if (attempt >= SHERPA_FETCH_MAX_ATTEMPTS) {
                throw IOException(
                    "sherpa-onnx AAR fetch failed after $attempt attempt(s): ${failure.message}",
                    failure,
                )
            }
            logger.warn(
                "sherpa-onnx AAR fetch attempt $attempt/$SHERPA_FETCH_MAX_ATTEMPTS failed: " +
                    "${failure.message}; retrying in $backoffMillis ms",
            )
            Thread.sleep(backoffMillis)
            backoffMillis *= SHERPA_RETRY_BACKOFF_MULTIPLIER
            attempt++
        }
    }
}

/** Single download attempt; transient HTTP statuses surface as [IOException]. */
private fun downloadSherpaAarOnce(
    url: String,
    stagingFile: File,
    logger: Logger,
) {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = SHERPA_CONNECT_TIMEOUT_SECONDS * 1000
    connection.readTimeout = SHERPA_READ_TIMEOUT_SECONDS * 1000
    try {
        val status = connection.responseCode
        // Explicit HTTP status handling (F1 R4-3): 429 and 5xx are transient
        // and retried by the caller; any other non-2xx fails fast with a clear
        // error instead of being hashed as if it were the artifact.
        if (status !in 200..299) {
            if (status == 429 || status in 500..599) {
                throw IOException("HTTP $status from $url")
            }
            error("sherpa-onnx AAR fetch failed: HTTP $status from $url")
        }
        logger.lifecycle("Fetching sherpa-onnx AAR from $url (HTTP $status)")
        val totalBytes = connection.contentLengthLong
        var downloadedBytes = 0L
        var nextProgressReportBytes = SHERPA_PROGRESS_LOG_INTERVAL_BYTES
        connection.inputStream.use { input ->
            stagingFile.outputStream().use { output ->
                val buffer = ByteArray(SHERPA_HASH_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    downloadedBytes += read
                    if (downloadedBytes >= nextProgressReportBytes) {
                        val totalSuffix = if (totalBytes > 0) " of $totalBytes" else ""
                        logger.lifecycle(
                            "sherpa-onnx AAR progress: $downloadedBytes$totalSuffix bytes downloaded",
                        )
                        nextProgressReportBytes += SHERPA_PROGRESS_LOG_INTERVAL_BYTES
                    }
                }
            }
        }
        logger.lifecycle("sherpa-onnx AAR download complete: $downloadedBytes bytes")
    } finally {
        connection.disconnect()
    }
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
        // Declared inputs (F1 R4-2): any change to the pinned URL, digest or
        // asset name invalidates the task, so changing a pin without bumping
        // the version can never leave stale UP-TO-DATE outputs that skip
        // digest verification.
        inputs.property("sherpaAarUrl", sherpaAarUrl)
        inputs.property("sherpaAarAsset", SHERPA_ONNX_AAR_ASSET)
        inputs.property("sherpaAarSha256", SHERPA_ONNX_SHA256)
        doLast {
            // Self-healing cache validity (F1 R4-1): the AAR must hash to the
            // pinned digest AND the POM must exist, be non-empty and parse as
            // XML — existence alone is not enough (a truncated POM is invalid).
            val cachedSha256 = if (sherpaAarFile.isFile) sha256Hex(sherpaAarFile) else null
            val pomValid = isValidSherpaPom(sherpaPomFile)
            val cacheValid = cachedSha256 == SHERPA_ONNX_SHA256 && pomValid
            if (!cacheValid) {
                logger.lifecycle(
                    "sherpa-onnx cache invalid " +
                        "(aar present: ${sherpaAarFile.isFile}, pom valid: $pomValid, " +
                        "digest match: ${cachedSha256 == SHERPA_ONNX_SHA256}); re-fetching.",
                )
                sherpaArtifactDir.mkdirs()
                val stagingFile =
                    sherpaArtifactDir
                        .toPath()
                        .resolve("$SHERPA_MAVEN_ARTIFACT-$sherpaVersion.aar.download")
                        .toFile()
                downloadSherpaAarWithRetry(sherpaAarUrl, stagingFile, logger)
                val downloadedSha256 = sha256Hex(stagingFile)
                check(downloadedSha256 == SHERPA_ONNX_SHA256) {
                    "sherpa-onnx AAR SHA-256 mismatch: expected " +
                        "$SHERPA_ONNX_SHA256 but was $downloadedSha256"
                }
                // The POM is written atomically BEFORE the AAR move (F1 R4-1):
                // a crash between the two can then only leave a POM with no
                // AAR — a state the validity check above detects and repairs —
                // never a cached AAR whose POM write was skipped.
                val pomStagingFile =
                    sherpaArtifactDir
                        .toPath()
                        .resolve("$SHERPA_MAVEN_ARTIFACT-$sherpaVersion.pom.download")
                        .toFile()
                pomStagingFile.writeText(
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
                Files.move(
                    pomStagingFile.toPath(),
                    sherpaPomFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
                Files.move(
                    stagingFile.toPath(),
                    sherpaAarFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            // Final verification of the bytes that will actually be consumed.
            // On the cached path the digest computed for the validity check is
            // reused instead of hashing a second time (F1 R4-4); after a fetch
            // the consumed bytes are re-hashed.
            val actualSha256 = cachedSha256?.takeIf { cacheValid } ?: sha256Hex(sherpaAarFile)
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

    // Room persistence (follow-up F2): persistent transcription history behind
    // the domain TranscriptionHistoryRepository port. room-runtime alone is
    // sufficient — since the 2.7.x line it bundles all coroutines/Flow DAO
    // support (suspend + Flow queries, InvalidationTracker); the room-ktx 2.8.5
    // artifact ships an empty classes.jar (0 classes, verified by AAR
    // inspection), so it is deliberately not added. The compiler runs through
    // the KSP plugin already applied to this module; Room 2.8.5 requires KSP
    // symbol-processing-api >= 2.0.10-1.0.24 (verified via its Gradle module
    // metadata), satisfied by the catalog's ksp pin.
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
