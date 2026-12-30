package com.stt.data.download

import com.google.common.truth.Truth.assertThat
import com.stt.data.engine.ManifestBackedActiveSherpaModelProvider
import com.stt.domain.ModelFileEntry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * JVM tests for the manifest-backed engine model provider (T3 handoff).
 * Temp dirs only — no model files, no native libraries (AGENTS.md §4).
 */
class ManifestBackedActiveSherpaModelProviderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val manifest =
        ActiveModelManifest(
            assetId = "parakeet-tdt-0.6b-v3-int8-ort",
            version = "b8f49bcce13ad74007ce089d9a67086f097aa7bd",
            files =
                listOf(
                    ModelFileEntry("encoder.int8.ort", "a".repeat(64)),
                    ModelFileEntry("decoder.int8.onnx", "b".repeat(64)),
                    ModelFileEntry("joiner.int8.onnx", "c".repeat(64)),
                    ModelFileEntry("tokens.txt", "d".repeat(64)),
                ),
        )

    private class Fixture(
        val directories: ModelDirectories,
        val manifestStore: ModelManifestStore,
    )

    private fun fixture(): Fixture {
        val directories = ModelDirectories(tempFolder.newFolder("models"))
        return Fixture(directories, ModelManifestStore(directories))
    }

    @Test
    fun resolve_noManifest_returnsNull() {
        val f = fixture()

        val paths = ManifestBackedActiveSherpaModelProvider(f.manifestStore, f.directories).resolve()

        assertThat(paths).isNull()
    }

    @Test
    fun resolve_manifestWithVersionDirectory_returnsManifestBackedPaths() {
        val f = fixture()
        f.manifestStore.writeActive(manifest)
        val versionDir = f.directories.versionDirectory(manifest.version)
        versionDir.mkdirs()

        val paths = ManifestBackedActiveSherpaModelProvider(f.manifestStore, f.directories).resolve()

        assertThat(paths).isNotNull()
        val resolvedPaths = checkNotNull(paths)
        assertThat(resolvedPaths.modelDirectory).isEqualTo(versionDir)
        // File names come from the manifest, not hardcoded (SherpaModelPaths.fromManifest).
        assertThat(paths.encoderFileName).isEqualTo("encoder.int8.ort")
        assertThat(paths.decoderFileName).isEqualTo("decoder.int8.onnx")
        assertThat(paths.joinerFileName).isEqualTo("joiner.int8.onnx")
        assertThat(paths.tokensFileName).isEqualTo("tokens.txt")
        assertThat(paths.requiredFileNames).containsExactlyElementsIn(manifest.files.map { it.name })
    }

    @Test
    fun resolve_manifestWithoutVersionDirectory_returnsNull() {
        val f = fixture()
        f.manifestStore.writeActive(manifest)
        // The version directory was never created (e.g. deleted after activation).

        val paths = ManifestBackedActiveSherpaModelProvider(f.manifestStore, f.directories).resolve()

        assertThat(paths).isNull()
    }

    @Test
    fun resolve_corruptManifest_returnsNull() {
        val f = fixture()
        f.directories.activeManifestFile.writeText("{ definitely not the manifest")

        val paths = ManifestBackedActiveSherpaModelProvider(f.manifestStore, f.directories).resolve()

        assertThat(paths).isNull()
    }

    @Test
    fun resolve_unsafeManifestVersion_returnsNullInsteadOfEscapingTheStore() {
        val f = fixture()
        // A manifest whose version would escape the models root if taken at
        // face value (writeActive performs no version validation — that is
        // the reader's job); the provider must refuse it, not resolve outside.
        val escaped =
            ActiveModelManifest(
                assetId = "test",
                version = "../outside",
                files = listOf(ModelFileEntry("encoder.int8.ort", "a".repeat(64))),
            )
        f.manifestStore.writeActive(escaped)

        val paths = ManifestBackedActiveSherpaModelProvider(f.manifestStore, f.directories).resolve()

        assertThat(paths).isNull()
    }
}
