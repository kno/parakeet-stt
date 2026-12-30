package com.stt.data.download

import com.stt.domain.ModelAsset
import com.stt.domain.ModelFileEntry

/**
 * The versioned activation manifest (AGENTS.md §5): records the model
 * version plus every file's name and pinned SHA-256 digest. Written atomically
 * and only after ALL checksums passed — its presence is what makes a model
 * active, so an update can never corrupt an in-use model.
 *
 * @property assetId id of the model distribution ([ModelAsset.id]).
 * @property version model version; names the versioned on-disk directory.
 * @property files activated files with their verified digests.
 */
data class ActiveModelManifest(
    val assetId: String,
    val version: String,
    val files: List<ModelFileEntry>,
) {
    /** Rebuilds the domain [ModelAsset] this manifest was activated from. */
    fun toModelAsset(): ModelAsset = ModelAsset(id = assetId, version = version, files = files)
}

/**
 * Outcome of reading the on-disk activation manifest — distinguishes "no
 * manifest" (the model is simply missing) from "manifest present but
 * unreadable" (corrupt state, reported as a typed failure).
 */
sealed interface ActiveManifestRead {
    /** No manifest file exists. */
    data object Absent : ActiveManifestRead

    /** A manifest file exists but could not be read or parsed. */
    data class Corrupt(
        val detail: String,
    ) : ActiveManifestRead

    /** A parsable manifest exists. */
    data class Found(
        val manifest: ActiveModelManifest,
    ) : ActiveManifestRead
}

/**
 * JSON codec for [ActiveModelManifest]. Hand-rolled on [MiniJson] to avoid
 * a serialization dependency; decoding is total — any schema deviation
 * yields null so callers report corrupt state instead of crashing.
 */
internal object ManifestCodec {
    private const val KEY_ASSET_ID = "assetId"
    private const val KEY_VERSION = "version"
    private const val KEY_FILES = "files"
    private const val KEY_NAME = "name"
    private const val KEY_SHA256 = "sha256"

    /** Serializes [manifest] to compact JSON. */
    fun encode(manifest: ActiveModelManifest): String {
        val filesJson =
            manifest.files.joinToString(
                prefix = "[",
                postfix = "]",
                separator = ",",
            ) { entry ->
                """{"$KEY_NAME":${MiniJson.encodeString(entry.name)},"$KEY_SHA256":${MiniJson.encodeString(entry.expectedSha256)}}"""
            }
        return buildString {
            append('{')
            append(""""$KEY_ASSET_ID":${MiniJson.encodeString(manifest.assetId)},""")
            append(""""$KEY_VERSION":${MiniJson.encodeString(manifest.version)},""")
            append(""""$KEY_FILES":$filesJson""")
            append('}')
        }
    }

    /**
     * Deserializes [text] into a manifest, or null when the text is not a
     * valid manifest document (bad JSON, wrong types, missing or empty
     * required fields, empty file list).
     */
    fun decodeText(text: String): ActiveModelManifest? {
        val root = MiniJson.parse(text) as? MiniJson.Value.Obj ?: return null
        val assetId = (root.members[KEY_ASSET_ID] as? MiniJson.Value.Str)?.value
        val version = (root.members[KEY_VERSION] as? MiniJson.Value.Str)?.value
        val filesValue = root.members[KEY_FILES] as? MiniJson.Value.Arr ?: return null
        if (assetId.isNullOrEmpty() || version.isNullOrEmpty() || filesValue.values.isEmpty()) {
            return null
        }
        val files =
            filesValue.values.mapNotNull { entryValue ->
                val entry = entryValue as? MiniJson.Value.Obj ?: return null
                val name = (entry.members[KEY_NAME] as? MiniJson.Value.Str)?.value
                val sha256 = (entry.members[KEY_SHA256] as? MiniJson.Value.Str)?.value
                if (name.isNullOrEmpty() || sha256.isNullOrEmpty()) null else ModelFileEntry(name, sha256)
            }
        if (files.size != filesValue.values.size) return null
        return ActiveModelManifest(assetId = assetId, version = version, files = files)
    }
}
