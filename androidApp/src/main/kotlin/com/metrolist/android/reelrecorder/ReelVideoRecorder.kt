/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.reelrecorder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ReelRecorderState {
    data object Idle : ReelRecorderState

    data class Recording(
        val elapsedMs: Long,
    ) : ReelRecorderState

    data class Paused(
        val elapsedMs: Long,
    ) : ReelRecorderState

    data object Finalizing : ReelRecorderState

    data class Ready(
        val file: File,
        val durationMs: Long,
    ) : ReelRecorderState

    data class Saved(
        val uri: Uri,
        val file: File,
        val durationMs: Long,
    ) : ReelRecorderState

    data class Error(
        val message: String,
    ) : ReelRecorderState
}

class ReelVideoRecorder(
    private val context: Context,
) {
    private val _state = MutableStateFlow<ReelRecorderState>(ReelRecorderState.Idle)
    val state: StateFlow<ReelRecorderState> = _state.asStateFlow()

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var currentClipFile: File? = null

    fun startRecording(
        template: ReelTemplate,
        songProvider: () -> ReelSongData?,
        positionMsProvider: () -> Long,
        isPlayingProvider: () -> Boolean = { true },
    ) {
        if (running.get()) return
        discardTempFile()

        val initialSong = songProvider()
        if (initialSong == null) {
            _state.value = ReelRecorderState.Error("No song playing")
            return
        }

        val dir = File(context.cacheDir, "reel_clips").apply { mkdirs() }
        val outputFile = File(dir, "aura_reel_${System.currentTimeMillis()}.mp4")
        currentClipFile = outputFile
        paused.set(false)
        running.set(true)
        _state.value = ReelRecorderState.Recording(0L)

        workerThread =
            Thread(
                {
                    runRecordingLoop(outputFile, template, songProvider, positionMsProvider, isPlayingProvider)
                },
                "AuraReelRecorder",
            ).apply {
                priority = Thread.NORM_PRIORITY + 1
                start()
            }
    }

    fun pauseRecording() {
        if (!running.get() || !paused.compareAndSet(false, true)) return
        AudioTapProcessor.shared.setPaused(true)
        val currentMs = (state.value as? ReelRecorderState.Recording)?.elapsedMs ?: 0L
        _state.value = ReelRecorderState.Paused(currentMs)
    }

    fun resumeRecording() {
        if (!running.get() || !paused.compareAndSet(true, false)) return
        AudioTapProcessor.shared.setPaused(false)
        val currentMs = (state.value as? ReelRecorderState.Paused)?.elapsedMs ?: 0L
        _state.value = ReelRecorderState.Recording(currentMs)
    }

    fun stopRecording() {
        if (!running.compareAndSet(true, false)) return
        paused.set(false)
        AudioTapProcessor.shared.setPaused(false)
        _state.value = ReelRecorderState.Finalizing
    }

    fun discardAndReset() {
        running.set(false)
        paused.set(false)
        AudioTapProcessor.shared.stopCapture()
        try {
            workerThread?.join(1_500)
        } catch (_: InterruptedException) {
        }
        workerThread = null
        discardTempFile()
        _state.value = ReelRecorderState.Idle
    }

    fun saveToGallery(
        file: File,
        songTitle: String,
        durationMs: Long,
    ): Uri? {
        if (!file.exists()) return null
        return runCatching {
            val safeTitle =
                songTitle
                    .replace(Regex("[^a-zA-Z0-9\\u0980-\\u09FF _-]"), "")
                    .trim()
                    .take(36)
                    .ifBlank { "Aura_Reel" }
            val fileName = "${safeTitle}_${System.currentTimeMillis()}.mp4"
            val values =
                ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.DURATION, durationMs)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Aura Music")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            _state.value = ReelRecorderState.Saved(uri = uri, file = file, durationMs = durationMs)
                        showSavedNotification(uri = uri, songTitle = songTitle, durationMs = durationMs)
            uri
        }.onFailure {
            Timber.e(it, "Failed to save reel to gallery")
        }.getOrNull()
    }

    fun shareVideo(uri: Uri) {
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        val chooser =
            Intent.createChooser(intent, "Share Lyric Reel").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(chooser)
    }

    private fun showSavedNotification(
        uri: Uri,
        songTitle: String,
        durationMs: Long,
    ) {
        runCatching {
            val channelId = "aura_reel_exports"
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel =
                    NotificationChannel(
                        channelId,
                        "Lyric Reel Exports",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description = "Notifications when Lyric Reel videos are saved to gallery"
                    }
                manager.createNotificationChannel(channel)
            }
            val viewIntent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "video/mp4")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            val pendingIntent =
                PendingIntent.getActivity(
                    context,
                    (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
                    viewIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
            val durText = "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
            val notification =
                NotificationCompat
                    .Builder(context, channelId)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Lyric Reel Saved")
                    .setContentText("$songTitle ($durText) • Tap to view in Gallery")
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()
            manager.notify(7741, notification)
        }.onFailure {
            Timber.w(it, "Could not show reel saved notification")
        }
    }
    
    private fun discardTempFile() {
        currentClipFile?.let { file ->
            runCatching { if (file.exists()) file.delete() }
        }
        currentClipFile = null
    }

    private fun runRecordingLoop(
        outputFile: File,
        template: ReelTemplate,
        songProvider: () -> ReelSongData?,
        positionMsProvider: () -> Long,
        isPlayingProvider: () -> Boolean,
    ) {
        val width = ReelCanvasRenderer.VIDEO_WIDTH
        val height = ReelCanvasRenderer.VIDEO_HEIGHT
        val fps = 30
        val frameIntervalNs = 1_000_000_000L / fps
        val frameIntervalUs = 1_000_000L / fps

        var videoCodec: MediaCodec? = null
        var audioCodec: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var videoTrackIndex = -1
        var audioTrackIndex = -1
        val muxerLock = Any()

        // Normalize video presentation timestamps to start at 0 us (fixes 13-14h uptime duration bug)
        var videoFrameCount = 0L
        var lastAudioPtsUs = -1L

        val tapFormat = AudioTapProcessor.shared.startCapture()
        val renderer = ReelCanvasRenderer()
        var activeRecordedNs = 0L
        var lastTickNs = System.nanoTime()
        var recordedDurationMs = 0L

        // Smooth position interpolation between PlayerViewModel polls
        var lastPolledPosMs = positionMsProvider()
        var lastPollTimeMs = System.currentTimeMillis()

        try {
            val videoFormat =
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 7_500_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
            videoCodec =
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                    configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    inputSurface = createInputSurface()
                    start()
                }

            val audioFormat =
                MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    tapFormat.sampleRateHz,
                    tapFormat.channelCount,
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
                }
            audioCodec =
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                    configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            fun tryStartMuxer() {
                if (!muxerStarted && videoTrackIndex >= 0 && audioTrackIndex >= 0) {
                    muxer?.start()
                    muxerStarted = true
                }
            }

            fun drainEncoder(
                codec: MediaCodec,
                isVideo: Boolean,
                endOfStream: Boolean,
            ) {
                val info = MediaCodec.BufferInfo()
                if (endOfStream && isVideo) {
                    runCatching { codec.signalEndOfInputStream() }
                }
                while (true) {
                    val outIndex = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> break

                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            synchronized(muxerLock) {
                                if (!muxerStarted) {
                                    val track = muxer!!.addTrack(codec.outputFormat)
                                    if (isVideo) videoTrackIndex = track else audioTrackIndex = track
                                    tryStartMuxer()
                                }
                            }
                        }

                        outIndex >= 0 -> {
                            val outBuffer = codec.getOutputBuffer(outIndex)
                            if (outBuffer != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                synchronized(muxerLock) {
                                    val track = if (isVideo) videoTrackIndex else audioTrackIndex
                                    if (muxerStarted && track >= 0) {
                                        if (isVideo) {
                                            info.presentationTimeUs = videoFrameCount * frameIntervalUs
                                            videoFrameCount++
                                        } else {
                                            if (info.presentationTimeUs <= lastAudioPtsUs) {
                                                info.presentationTimeUs = lastAudioPtsUs + 1_000L
                                            }
                                            lastAudioPtsUs = info.presentationTimeUs
                                        }
                                        outBuffer.position(info.offset)
                                        outBuffer.limit(info.offset + info.size)
                                        muxer?.writeSampleData(track, outBuffer, info)
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }
            }

            val audioActive = AtomicBoolean(true)
            val audioThread =
                Thread(
                    {
                        var totalAudioSamples = 0L
                        val bytesPerFrame = tapFormat.channelCount * 2
                        val ac = audioCodec!!
                        while (audioActive.get() || running.get()) {
                            if (paused.get()) {
                                try {
                                    Thread.sleep(15L)
                                } catch (_: InterruptedException) {
                                    break
                                }
                                continue
                            }
                            val pcm = AudioTapProcessor.shared.pollPcm(12L)
                            if (pcm != null && pcm.isNotEmpty()) {
                                var offset = 0
                                while (offset < pcm.size) {
                                    val inIndex = ac.dequeueInputBuffer(5_000L)
                                    if (inIndex < 0) break
                                    val inBuf = ac.getInputBuffer(inIndex) ?: break
                                    inBuf.clear()
                                    val chunk = minOf(inBuf.capacity(), pcm.size - offset)
                                    inBuf.put(pcm, offset, chunk)
                                    val ptsUs = (totalAudioSamples * 1_000_000L) / tapFormat.sampleRateHz
                                    ac.queueInputBuffer(inIndex, 0, chunk, ptsUs, 0)
                                    totalAudioSamples += chunk / bytesPerFrame
                                    offset += chunk
                                }
                            }
                            drainEncoder(ac, isVideo = false, endOfStream = false)
                            if (!running.get() && pcm == null) break
                        }
                        val eosIndex = ac.dequeueInputBuffer(10_000L)
                        if (eosIndex >= 0) {
                            val ptsUs = (totalAudioSamples * 1_000_000L) / tapFormat.sampleRateHz
                            ac.queueInputBuffer(eosIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        }
                        drainEncoder(ac, isVideo = false, endOfStream = true)
                    },
                    "AuraReelAudioEncoder",
                ).apply { start() }

            var nextFrameNs = System.nanoTime()
            val surface = inputSurface!!
            val vc = videoCodec!!

            while (running.get()) {
                val nowNs = System.nanoTime()
                if (paused.get()) {
                    lastTickNs = nowNs
                    nextFrameNs = nowNs + frameIntervalNs
                    _state.value = ReelRecorderState.Paused(recordedDurationMs)
                    try {
                        Thread.sleep(30L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                val song = songProvider() ?: break
                activeRecordedNs += (nowNs - lastTickNs).coerceIn(0L, frameIntervalNs * 3L)
                lastTickNs = nowNs
                recordedDurationMs = activeRecordedNs / 1_000_000L
                _state.value = ReelRecorderState.Recording(recordedDurationMs)

                // Interpolate playback position smoothly between player ticks for silky 30fps lyric scrolling
                val polledPos = positionMsProvider()
                val nowMs = System.currentTimeMillis()
                if (polledPos != lastPolledPosMs) {
                    lastPolledPosMs = polledPos
                    lastPollTimeMs = nowMs
                }
                val smoothPosMs =
                    if (isPlayingProvider()) {
                        lastPolledPosMs + (nowMs - lastPollTimeMs).coerceIn(0L, 450L)
                    } else {
                        lastPolledPosMs
                    }

                val canvas =
                    try {
                        surface.lockHardwareCanvas()
                    } catch (_: Throwable) {
                        surface.lockCanvas(null)
                    }
                try {
                    renderer.drawFrame(
                        canvas = canvas,
                        template = template,
                        song = song,
                        positionMs = smoothPosMs,
                        elapsedSec = recordedDurationMs / 1000f,
                        amplitude = AudioTapProcessor.shared.currentAmplitude,
                    )
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }

                drainEncoder(vc, isVideo = true, endOfStream = false)

                nextFrameNs += frameIntervalNs
                val sleepMs = (nextFrameNs - System.nanoTime()) / 1_000_000L
                if (sleepMs > 1L) {
                    try {
                        Thread.sleep(sleepMs)
                    } catch (_: InterruptedException) {
                        break
                    }
                } else if (sleepMs < -100L) {
                    nextFrameNs = System.nanoTime()
                }
            }

            audioActive.set(false)
            AudioTapProcessor.shared.stopCapture()
            drainEncoder(vc, isVideo = true, endOfStream = true)
            audioThread.join(2_000L)

            synchronized(muxerLock) {
                if (muxerStarted) {
                    muxer?.stop()
                }
            }

            val finalDurationMs = maxOf(recordedDurationMs, (videoFrameCount * frameIntervalUs) / 1000L)
            if (outputFile.exists() && outputFile.length() > 1024L && finalDurationMs >= 300L) {
                _state.value = ReelRecorderState.Ready(outputFile, finalDurationMs)
            } else {
                discardTempFile()
                _state.value = ReelRecorderState.Error("Clip too short")
            }
        } catch (t: Throwable) {
            Timber.e(t, "Lyric reel recording failed")
            AudioTapProcessor.shared.stopCapture()
            discardTempFile()
            _state.value = ReelRecorderState.Error(t.message ?: "Recording failed")
        } finally {
            running.set(false)
            paused.set(false)
            AudioTapProcessor.shared.stopCapture()
            runCatching { videoCodec?.stop() }
            runCatching { videoCodec?.release() }
            runCatching { audioCodec?.stop() }
            runCatching { audioCodec?.release() }
            runCatching { inputSurface?.release() }
            runCatching { muxer?.release() }
        }
    }
}
