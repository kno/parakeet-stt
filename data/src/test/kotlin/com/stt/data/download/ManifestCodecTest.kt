package com.stt.data.download

import com.google.common.truth.Truth.assertThat
import com.stt.domain.ModelFileEntry
import org.junit.Test

/** JVM tests for the activation-manifest JSON codec. No network, no files. */
class ManifestCodecTest {
    private val manifest =
        ActiveModelManifest(
            assetId = "parakeet-tdt-0.6b-v3-int8-ort",
            version = "b8f49bcce13ad74007ce089d9a67086f097aa7bd",
            files =
                listOf(
                    ModelFileEntry("encoder.int8.ort", "895f81ba693202751fd60bb76d9e99e9be506c7f13ca80ea583203741ec4dd19"),
                    ModelFileEntry("tokens.txt", "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
                ),
        )

    @Test
    fun encodeDecode_roundTrips() {
        val decoded = ManifestCodec.decodeText(ManifestCodec.encode(manifest))

        assertThat(decoded).isEqualTo(manifest)
    }

    @Test
    fun decode_notJson_returnsNull() {
        assertThat(ManifestCodec.decodeText("not json at all")).isNull()
        assertThat(ManifestCodec.decodeText("")).isNull()
        assertThat(ManifestCodec.decodeText("[1,2,3]")).isNull()
    }

    @Test
    fun decode_missingOrEmptyRequiredFields_returnsNull() {
        assertThat(ManifestCodec.decodeText("""{"version":"v","files":[{"name":"a","sha256":"b"}]}""")).isNull()
        assertThat(ManifestCodec.decodeText("""{"assetId":"","version":"v","files":[{"name":"a","sha256":"b"}]}""")).isNull()
        assertThat(ManifestCodec.decodeText("""{"assetId":"a","version":"","files":[{"name":"a","sha256":"b"}]}""")).isNull()
        assertThat(ManifestCodec.decodeText("""{"assetId":"a","version":"v","files":[]}""")).isNull()
        assertThat(ManifestCodec.decodeText("""{"assetId":"a","version":"v"}""")).isNull()
    }

    @Test
    fun decode_wrongTypes_returnsNull() {
        assertThat(ManifestCodec.decodeText("""{"assetId":1,"version":"v","files":[{"name":"a","sha256":"b"}]}""")).isNull()
        assertThat(ManifestCodec.decodeText("""{"assetId":"a","version":"v","files":{"name":"a"}}""")).isNull()
        assertThat(ManifestCodec.decodeText("""{"assetId":"a","version":"v","files":[{"name":"a"}]}""")).isNull()
        assertThat(ManifestCodec.decodeText("""{"assetId":"a","version":"v","files":[{"name":"","sha256":"b"}]}""")).isNull()
    }

    @Test
    fun decode_extraUnknownKeys_tolerated() {
        val json =
            """{"assetId":"a","version":"v","futureKey":42,"files":[{"name":"a","sha256":"b","extra":true}]}"""

        assertThat(ManifestCodec.decodeText(json))
            .isEqualTo(ActiveModelManifest("a", "v", listOf(ModelFileEntry("a", "b"))))
    }
}
