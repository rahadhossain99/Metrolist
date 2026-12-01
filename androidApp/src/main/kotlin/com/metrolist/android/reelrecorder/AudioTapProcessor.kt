/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.reelrecorder

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

data class TapAudioFormat(
    val sampleRateHz: Int,
    val channelCount: Int,
)

@OptIn(UnstableApi::class)
class AudioTapProcessor private constructor() : BaseAudioProcessor() {
    private val recording = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val pcmQueue = ArrayBlockingQueue<ByteArray>(192)

    @Volatile
    var sampleRateHz: Int = 48_000
        private set

    @Volatile
    var channelCount: Int = 2
        private set

    @Volatile
    var currentAmplitude: Float = 0f
        private set

    fun startCapture(): TapAudioFormat {
        pcmQueue.clear()
        paused.set(false)
        recording.set(true)
        return TapAudioFormat(
            sampleRateHz = sampleRateHz.coerceIn(8_000, 96_000),
            channelCount = channelCount.coerceIn(1, 2),
        )
    }

    fun setPaused(isPaused: Boolean) {
        paused.set(isPaused)
        if (isPaused) {
            pcmQueue.clear()
        }
    }

    fun stopCapture() {
        recording.set(false)
        paused.set(false)
        pcmQueue.clear()
    }

    fun pollPcm(timeoutMs: Long): ByteArray? = pcmQueue.poll(timeoutMs, TimeUnit.MILLISECONDS)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        if (inputAudioFormat.sampleRate > 0) {
            sampleRateHz = inputAudioFormat.sampleRate
        }
        if (inputAudioFormat.channelCount in 1..2) {
            channelCount = inputAudioFormat.channelCount
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val startPos = inputBuffer.position()
        val limit = inputBuffer.limit()

        if (recording.get() && !paused.get()) {
            val copy = ByteArray(remaining)
            val dup = inputBuffer.duplicate()
            dup.get(copy)
            if (!pcmQueue.offer(copy)) {
                pcmQueue.poll()
                pcmQueue.offer(copy)
            }
            updateAmplitudeFromPcm16(copy)
        } else {
            currentAmplitude = currentAmplitude * 0.85f
        }

        val output = replaceOutputBuffer(remaining)
        inputBuffer.position(startPos)
        inputBuffer.limit(limit)
        output.put(inputBuffer)
        output.flip()
    }

    private fun updateAmplitudeFromPcm16(bytes: ByteArray) {
        if (bytes.size < 4) return
        var sumSq = 0.0
        var count = 0
        var i = 0
        val step = maxOf(2, (bytes.size / 64) and -2)
        while (i + 1 < bytes.size) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toInt()
            val norm = abs(sample) / 32768.0
            sumSq += norm * norm
            count++
            i += step
        }
        if (count > 0) {
            val rms = sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
            currentAmplitude = (currentAmplitude * 0.55f + (rms * 2.2f).coerceIn(0f, 1f) * 0.45f)
        }
    }

    companion object {
        val shared: AudioTapProcessor = AudioTapProcessor()
    }
}
