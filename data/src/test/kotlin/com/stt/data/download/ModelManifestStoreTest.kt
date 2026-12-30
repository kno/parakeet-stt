package com.stt.data.download

import com.google.common.truth.Truth.assertThat
import com.stt.domain.ModelFileEntry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** JVM tests for the activation-manifest store. Temp dirs only, no network. */
class ModelManifestStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val manifest =
        ActiveModelManifest(
            assetId = "test-model",
            version = "revision-1",
            files = listOf(ModelFileEntry("encoder.test.ort", "a".repeat(64))),
        )

    private class Fixture(
        val directories: ModelDirectories,
        val store: ModelManifestStore,
    )

    private fun fixture(): Fixture {
        val directories = ModelDirectories(tempFolder.newFolder("models"))
        return Fixture(directories, ModelManifestStore(directories))
    }

    @Test
    fun readActive_noManifestFile_absent() {
        val result = fixture().store.readActive()

        assertThat(result).isEqualTo(ActiveManifestRead.Absent)
    }

    @Test
    fun writeThenRead_roundTrips() {
        val f = fixture()

        f.store.writeActive(manifest)

        assertThat(f.store.readActive()).isEqualTo(ActiveManifestRead.Found(manifest))
    }

    @Test
    fun readActive_garbageFile_corrupt() {
        val f = fixture()
        f.directories.activeManifestFile.writeText("{ this is not json")

        assertThat(f.store.readActive()).isInstanceOf(ActiveManifestRead.Corrupt::class.java)
    }

    @Test
    fun readActive_validJsonWrongSchema_corrupt() {
        val f = fixture()
        f.directories.activeManifestFile.writeText("""{"assetId":"a"}""")

        assertThat(f.store.readActive()).isInstanceOf(ActiveManifestRead.Corrupt::class.java)
    }

    @Test
    fun writeActive_overwritesAtomicallyAndLeavesNoTempFile() {
        val f = fixture()
        val second = manifest.copy(version = "revision-2")

        f.store.writeActive(manifest)
        f.store.writeActive(second)

        assertThat(f.store.readActive()).isEqualTo(ActiveManifestRead.Found(second))
        val modelsRoot = checkNotNull(f.directories.activeManifestFile.parentFile)
        val leftovers = modelsRoot.listFiles { file -> file.name.endsWith(".tmp") }
        assertThat(leftovers).isEmpty()
    }

    @Test
    fun deleteActive_manifestPresent_removesIt() {
        val f = fixture()
        f.store.writeActive(manifest)

        val deleted = f.store.deleteActive()

        assertThat(deleted).isTrue()
        assertThat(f.store.readActive()).isEqualTo(ActiveManifestRead.Absent)
        assertThat(f.directories.activeManifestFile.exists()).isFalse()
    }

    @Test
    fun deleteActive_noManifest_isIdempotentNoOp() {
        val f = fixture()

        assertThat(f.store.deleteActive()).isFalse()
    }
}
