package com.stt.data.download

import java.io.File
import java.security.MessageDigest

/**
 * Streaming SHA-256 hashing for model files. Files are hashed in bounded
 * chunks so multi-hundred-megabyte weights never need to fit in memory
 * (AGENTS.md §3: no magic numbers, no unbounded buffers).
 */
internal object ModelFileDigests {
    private const val HASH_BUFFER_BYTES = 64 * 1024

    /**
     * SHA-256 of [file] as lowercase hex.
     *
     * @throws java.io.IOException when the file cannot be read.
     * @throws java.security.NoSuchAlgorithmException when SHA-256 is
     *   unavailable (impossible on any supported Android/JVM runtime).
     */
    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(HASH_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }
}
