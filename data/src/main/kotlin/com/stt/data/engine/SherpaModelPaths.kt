package com.stt.data.engine

import com.stt.domain.ModelAsset
import java.io.File

/**
 * Filesystem location of the active model distribution's files, keyed by the
 * role sherpa-onnx's transducer configuration expects.
 *
 * File names are supplied by the [ModelAsset] manifest (the domain model is
 * filename-agnostic; AGENTS.md §5) via [fromManifest] — the engine itself
 * never hardcodes model file names. Real names per spec log L4:
 * `encoder.int8.ort`, `decoder.int8.onnx`, `joiner.int8.onnx`, `tokens.txt`.
 */
data class SherpaModelPaths(
    val modelDirectory: File,
    val encoderFileName: String,
    val decoderFileName: String,
    val joinerFileName: String,
    val tokensFileName: String,
) {
    /** All file names that must exist before the engine can load the model. */
    val requiredFileNames: List<String> =
        listOf(
            encoderFileName,
            decoderFileName,
            joinerFileName,
            tokensFileName,
        )

    /** Path of [fileName] inside [modelDirectory]. */
    fun fileFor(fileName: String): File = File(modelDirectory, fileName)

    /**
     * Names of the required files that are not present as files in
     * [modelDirectory]. Empty when the model is complete.
     */
    fun missingRequiredFiles(): List<String> = requiredFileNames.filterNot { fileFor(it).isFile }

    companion object {
        private const val ROLE_ENCODER = "encoder"
        private const val ROLE_DECODER = "decoder"
        private const val ROLE_JOINER = "joiner"
        private const val ROLE_TOKENS = "tokens"

        /**
         * Resolves role file names from a [ModelAsset] manifest. sherpa-onnx
         * model files follow the naming convention `<role>.<extension>`
         * (e.g. `encoder.int8.ort`, `tokens.txt`); the first manifest entry
         * whose name starts with `"$role."` fills that role.
         *
         * @return the resolved paths, or null when any of the four roles
         *   (encoder, decoder, joiner, tokens) has no matching manifest
         *   entry — callers report that as a typed engine failure.
         */
        fun fromManifest(
            asset: ModelAsset,
            directory: File,
        ): SherpaModelPaths? {
            fun fileNameForRole(role: String): String? =
                asset.files
                    .firstOrNull { it.name.startsWith("$role.") }
                    ?.name

            val encoder = fileNameForRole(ROLE_ENCODER) ?: return null
            val decoder = fileNameForRole(ROLE_DECODER) ?: return null
            val joiner = fileNameForRole(ROLE_JOINER) ?: return null
            val tokens = fileNameForRole(ROLE_TOKENS) ?: return null
            return SherpaModelPaths(
                modelDirectory = directory,
                encoderFileName = encoder,
                decoderFileName = decoder,
                joinerFileName = joiner,
                tokensFileName = tokens,
            )
        }
    }
}
