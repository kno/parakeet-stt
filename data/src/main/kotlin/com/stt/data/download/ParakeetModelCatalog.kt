package com.stt.data.download

import com.stt.domain.ModelAsset
import com.stt.domain.ModelFileEntry

/**
 * Pinned metadata for the only model distribution this app downloads: the
 * NVIDIA Parakeet TDT 0.6B v3 int8 export, served from the public Hugging
 * Face repository `NoteBridge/parakeet-tdt-0.6b-v3-int8-ort` (license
 * CC-BY-4.0; the app only downloads — it never redistributes or re-hosts the
 * bytes; AGENTS.md §5).
 *
 * Every digest and size below is pinned from the upstream repository's
 * published metadata and verified against the downloaded bytes before
 * activation — never accepted blindly from the download stream
 * (AGENTS.md §5 digest-pinning rule).
 *
 * Digest evidence (HF API `GET /api/models/NoteBridge/parakeet-tdt-0.6b-v3-int8-ort?blobs=true`,
 * revision `b8f49bcce13ad74007ce089d9a67086f097aa7bd`):
 * - `encoder.int8.ort`, `decoder.int8.onnx`, `joiner.int8.onnx` are LFS
 *   files; their `siblings[].lfs.sha256` values are the files' SHA-256
 *   digests and are pinned verbatim below.
 * - `tokens.txt` is NOT an LFS file (no `lfs` entry). Its SHA-256 was
 *   computed once by downloading the file from the pinned resolve URL and
 *   hashing it locally; the download was additionally verified against the
 *   API's git blob sha1 (`fc43e1c723e262df60b70e1919614417162d1fe2`,
 *   reproduced with `git hash-object`), proving the hashed bytes are exactly
 *   the pinned revision's file.
 */
object ParakeetModelCatalog {
    /** Stable identifier of this model distribution ([ModelAsset.id]). */
    const val MODEL_ID: String = "parakeet-tdt-0.6b-v3-int8-ort"

    /** Upstream Hugging Face repository (owner/name). */
    const val REPO_ID: String = "NoteBridge/parakeet-tdt-0.6b-v3-int8-ort"

    /** Pinned upstream revision (git commit sha). Downloads never move. */
    const val REVISION: String = "b8f49bcce13ad74007ce089d9a67086f097aa7bd"

    /**
     * On-disk model version used for versioned directories (AGENTS.md §5:
     * an update can never corrupt an in-use model). Pinned to [REVISION] so
     * a revision bump always lands in a fresh directory.
     */
    const val MODEL_VERSION: String = REVISION

    /**
     * SHA-256 of `encoder.int8.ort` (LFS `lfs.sha256`, 653,874,672 bytes).
     */
    const val ENCODER_SHA256: String =
        "895f81ba693202751fd60bb76d9e99e9be506c7f13ca80ea583203741ec4dd19"

    /** SHA-256 of `decoder.int8.onnx` (LFS `lfs.sha256`, 11,845,274 bytes). */
    const val DECODER_SHA256: String =
        "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"

    /** SHA-256 of `joiner.int8.onnx` (LFS `lfs.sha256`, 6,355,277 bytes). */
    const val JOINER_SHA256: String =
        "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"

    /**
     * SHA-256 of `tokens.txt` (non-LFS). Computed from a one-time download
     * of the pinned revision's resolve URL; the download was verified
     * against the API git blob sha1 [TOKENS_GIT_BLOB_SHA1] before hashing.
     */
    const val TOKENS_SHA256: String =
        "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"

    /**
     * Git blob sha1 of `tokens.txt` as published by the HF API
     * (`siblings[].blobId`). Not a SHA-256 — kept as provenance evidence for
     * [TOKENS_SHA256] only; verification always uses SHA-256.
     */
    const val TOKENS_GIT_BLOB_SHA1: String = "fc43e1c723e262df60b70e1919614417162d1fe2"

    /** Expected size of `encoder.int8.ort` in bytes (upstream metadata). */
    const val ENCODER_SIZE_BYTES: Long = 653_874_672L

    /** Expected size of `decoder.int8.onnx` in bytes (upstream metadata). */
    const val DECODER_SIZE_BYTES: Long = 11_845_274L

    /** Expected size of `joiner.int8.onnx` in bytes (upstream metadata). */
    const val JOINER_SIZE_BYTES: Long = 6_355_277L

    /** Expected size of `tokens.txt` in bytes (upstream metadata). */
    const val TOKENS_SIZE_BYTES: Long = 93_939L

    private const val RESOLVE_URL_TEMPLATE =
        "https://huggingface.co/%s/resolve/%s/%s"

    /**
     * The pinned [ModelAsset] this app downloads: the four real file names
     * from the upstream repo (spec log L4) with their pinned digests.
     */
    val ASSET: ModelAsset =
        ModelAsset(
            id = MODEL_ID,
            version = MODEL_VERSION,
            files =
                listOf(
                    ModelFileEntry(ENCODER_FILE_NAME, ENCODER_SHA256),
                    ModelFileEntry(DECODER_FILE_NAME, DECODER_SHA256),
                    ModelFileEntry(JOINER_FILE_NAME, JOINER_SHA256),
                    ModelFileEntry(TOKENS_FILE_NAME, TOKENS_SHA256),
                ),
        )

    /** File name of the encoder weights. */
    const val ENCODER_FILE_NAME: String = "encoder.int8.ort"

    /** File name of the decoder weights. */
    const val DECODER_FILE_NAME: String = "decoder.int8.onnx"

    /** File name of the joiner weights. */
    const val JOINER_FILE_NAME: String = "joiner.int8.onnx"

    /** File name of the tokenizer vocabulary. */
    const val TOKENS_FILE_NAME: String = "tokens.txt"

    /**
     * Resolve URL of [fileName] at the pinned revision. Hugging Face
     * redirects resolve URLs to its CDN; the HTTP layer follows redirects.
     */
    fun resolveUrl(fileName: String): String = RESOLVE_URL_TEMPLATE.format(REPO_ID, REVISION, fileName)

    /**
     * Pinned expected size of [fileName] in bytes, or null for files outside
     * this catalog. Used as the progress total when the server does not
     * publish a content length; the digest check remains the authority on
     * correctness.
     */
    fun pinnedSizeBytes(fileName: String): Long? =
        when (fileName) {
            ENCODER_FILE_NAME -> ENCODER_SIZE_BYTES
            DECODER_FILE_NAME -> DECODER_SIZE_BYTES
            JOINER_FILE_NAME -> JOINER_SIZE_BYTES
            TOKENS_FILE_NAME -> TOKENS_SIZE_BYTES
            else -> null
        }
}
