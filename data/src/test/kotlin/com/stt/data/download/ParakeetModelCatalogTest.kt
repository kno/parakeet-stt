package com.stt.data.download

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Guards the pinned catalog constants (spec log L4: real file names, pinned
 * revision, upstream sizes). Pure constant checks — no network, no files.
 */
class ParakeetModelCatalogTest {
    @Test
    fun asset_listsTheRealFileNamesInOrder() {
        assertThat(ParakeetModelCatalog.ASSET.files.map { it.name })
            .containsExactly(
                "encoder.int8.ort",
                "decoder.int8.onnx",
                "joiner.int8.onnx",
                "tokens.txt",
            ).inOrder()
    }

    @Test
    fun asset_digestsAreLowercaseSha256Hex() {
        ParakeetModelCatalog.ASSET.files.forEach { entry ->
            assertThat(entry.expectedSha256.matches(Regex("^[0-9a-f]{64}$"))).isTrue()
        }
    }

    @Test
    fun asset_idAndVersionArePinned() {
        assertThat(ParakeetModelCatalog.ASSET.id).isEqualTo("parakeet-tdt-0.6b-v3-int8-ort")
        assertThat(ParakeetModelCatalog.ASSET.version).isEqualTo("b8f49bcce13ad74007ce089d9a67086f097aa7bd")
        assertThat(ParakeetModelCatalog.REPO_ID).isEqualTo("NoteBridge/parakeet-tdt-0.6b-v3-int8-ort")
    }

    @Test
    fun resolveUrl_targetsThePinnedRevisionOfThePinnedRepo() {
        val url = ParakeetModelCatalog.resolveUrl("encoder.int8.ort")

        assertThat(url)
            .isEqualTo(
                "https://huggingface.co/NoteBridge/parakeet-tdt-0.6b-v3-int8-ort" +
                    "/resolve/b8f49bcce13ad74007ce089d9a67086f097aa7bd/encoder.int8.ort",
            )
    }

    @Test
    fun pinnedSizes_matchUpstreamMetadata() {
        assertThat(ParakeetModelCatalog.pinnedSizeBytes("encoder.int8.ort")).isEqualTo(653_874_672L)
        assertThat(ParakeetModelCatalog.pinnedSizeBytes("decoder.int8.onnx")).isEqualTo(11_845_274L)
        assertThat(ParakeetModelCatalog.pinnedSizeBytes("joiner.int8.onnx")).isEqualTo(6_355_277L)
        assertThat(ParakeetModelCatalog.pinnedSizeBytes("tokens.txt")).isEqualTo(93_939L)
        assertThat(ParakeetModelCatalog.pinnedSizeBytes("unknown.bin")).isNull()
    }

    @Test
    fun tokensDigestEvidence_recordsVerifiedValues() {
        // SHA-256 of tokens.txt computed from a one-time download of the
        // pinned revision (task T3 evidence); the git blob sha1 below is the
        // API's published blobId, used to verify that download's provenance.
        assertThat(ParakeetModelCatalog.TOKENS_SHA256)
            .isEqualTo("d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d")
        assertThat(ParakeetModelCatalog.TOKENS_GIT_BLOB_SHA1)
            .isEqualTo("fc43e1c723e262df60b70e1919614417162d1fe2")
    }
}
