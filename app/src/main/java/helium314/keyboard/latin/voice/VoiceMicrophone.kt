// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** 16 kHz, 16-bit, mono sound for [OnlyWhispersInput]. Opening it can fail when another app has the microphone. */
internal class VoiceMicrophone : AutoCloseable {
    @SuppressLint("MissingPermission") // checked before a dictation starts
    private val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 32_000)

    fun start() = record.startRecording()

    fun read(part: ByteArray): Int = record.read(part, 0, part.size)

    override fun close() = record.release()
}
