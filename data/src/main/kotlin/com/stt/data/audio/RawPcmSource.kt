package com.stt.data.audio

import android.media.AudioRecord

/**
 * Seam between the capture read loop and the concrete audio source, so the
 * loop's semantics (read → convert → emit, error handling, release) are
 * unit-testable on the JVM without Android or native code (AGENTS.md §4).
 */
interface RawPcmSource {
    /**
     * Reads up to [buffer].size bytes of little-endian 16-bit PCM.
     *
     * @return the number of bytes read (> 0), or a negative
     *   [android.media.AudioRecord] error code when the read failed.
     */
    fun readInto(buffer: ByteArray): Int

    /**
     * Stops capture (if active) and releases the underlying resources.
     * Idempotent; for hardware-backed sources this turns off the microphone.
     */
    fun release()
}

/**
 * [RawPcmSource] backed by a started [android.media.AudioRecord]. The only
 * Android-dependent piece of the capture path besides [MicRecorder] itself;
 * native behavior is validated on-device (task T6).
 */
class AndroidRawPcmSource(
    private val record: AudioRecord,
) : RawPcmSource {
    override fun readInto(buffer: ByteArray): Int = record.read(buffer, 0, buffer.size)

    override fun release() {
        try {
            record.stop()
        } catch (state: IllegalStateException) {
            // The record was already stopped (e.g. by the platform); nothing
            // to stop — release still runs below.
            android.util.Log.d("AndroidRawPcmSource", "AudioRecord already stopped", state)
        }
        record.release()
    }
}
