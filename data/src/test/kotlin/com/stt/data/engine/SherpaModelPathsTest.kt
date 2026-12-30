package com.stt.data.engine

import com.google.common.truth.Truth.assertThat
import com.stt.domain.ModelAsset
import com.stt.domain.ModelFileEntry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * JVM tests for model-path resolution and missing-file validation. Uses a
 * temp directory only — no model files, no native libraries (AGENTS.md §4).
 */
class SherpaModelPathsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun missingRequiredFiles_listsAbsentFiles() {
        val paths = pathsWith(fileNames = emptySet())

        assertThat(paths.missingRequiredFiles())
            .containsExactly("encoder.int8.ort", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
            .inOrder()
    }

    @Test
    fun missingRequiredFiles_partialModel_listsOnlyMissingOnes() {
        val present = setOf("encoder.int8.ort", "tokens.txt")
        val paths = pathsWith(fileNames = present)

        assertThat(paths.missingRequiredFiles())
            .containsExactly("decoder.int8.onnx", "joiner.int8.onnx")
            .inOrder()
    }

    @Test
    fun missingRequiredFiles_completeModel_isEmpty() {
        val paths = pathsWith(fileNames = REQUIRED_FILES)

        assertThat(paths.missingRequiredFiles()).isEmpty()
    }

    @Test
    fun missingRequiredFiles_directoryWithoutExtensionIsNotAFile() {
        // A directory named like a required file must not count as present.
        tempFolder.newFolder("tokens.txt")
        val paths =
            SherpaModelPaths(
                modelDirectory = tempFolder.root,
                encoderFileName = "encoder.int8.ort",
                decoderFileName = "decoder.int8.onnx",
                joinerFileName = "joiner.int8.onnx",
                tokensFileName = "tokens.txt",
            )

        assertThat(paths.missingRequiredFiles()).contains("tokens.txt")
    }

    @Test
    fun fromManifest_resolvesRealParakeetFileNames() {
        val paths =
            SherpaModelPaths.fromManifest(
                asset = manifest(),
                directory = tempFolder.root,
            )

        assertThat(paths).isNotNull()
        val resolved = requireNotNull(paths)
        assertThat(resolved.modelDirectory).isEqualTo(tempFolder.root)
        assertThat(resolved.encoderFileName).isEqualTo("encoder.int8.ort")
        assertThat(resolved.decoderFileName).isEqualTo("decoder.int8.onnx")
        assertThat(resolved.joinerFileName).isEqualTo("joiner.int8.onnx")
        assertThat(resolved.tokensFileName).isEqualTo("tokens.txt")
    }

    @Test
    fun fromManifest_missingRole_returnsNull() {
        val incomplete =
            ModelAsset(
                id = "parakeet",
                version = "v1",
                files =
                    listOf(
                        ModelFileEntry("encoder.int8.ort", "aa"),
                        ModelFileEntry("decoder.int8.onnx", "bb"),
                        ModelFileEntry("tokens.txt", "dd"),
                        // joiner intentionally absent
                    ),
            )

        assertThat(SherpaModelPaths.fromManifest(incomplete, tempFolder.root)).isNull()
    }

    @Test
    fun fromManifest_emptyManifest_returnsNull() {
        val empty = ModelAsset(id = "parakeet", version = "v1", files = emptyList())

        assertThat(SherpaModelPaths.fromManifest(empty, tempFolder.root)).isNull()
    }

    private fun pathsWith(fileNames: Set<String>): SherpaModelPaths {
        fileNames.forEach { tempFolder.newFile(it) }
        return SherpaModelPaths(
            modelDirectory = tempFolder.root,
            encoderFileName = "encoder.int8.ort",
            decoderFileName = "decoder.int8.onnx",
            joinerFileName = "joiner.int8.onnx",
            tokensFileName = "tokens.txt",
        )
    }

    private fun manifest() =
        ModelAsset(
            id = "parakeet",
            version = "v1",
            files =
                listOf(
                    ModelFileEntry("encoder.int8.ort", "aa"),
                    ModelFileEntry("decoder.int8.onnx", "bb"),
                    ModelFileEntry("joiner.int8.onnx", "cc"),
                    ModelFileEntry("tokens.txt", "dd"),
                ),
        )

    private companion object {
        val REQUIRED_FILES = setOf("encoder.int8.ort", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
    }
}
