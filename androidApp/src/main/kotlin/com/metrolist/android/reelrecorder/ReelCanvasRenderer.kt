/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.reelrecorder

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.metrolist.shared.model.LyricsEntry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class ReelCanvasRenderer {
    companion object {
        const val VIDEO_WIDTH = 1080
        const val VIDEO_HEIGHT = 1920
    }

    private var smoothActiveIndex = 0f
    private var lastSongId: String? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
    private val titlePaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    private val subtitlePaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
    private val lyricPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

    fun reset() {
        smoothActiveIndex = 0f
        lastSongId = null
    }

    fun renderPreviewBitmap(
        template: ReelTemplate,
        song: ReelSongData,
        positionMs: Long,
        width: Int = 216,
        height: Int = 384,
    ): Bitmap {
        reset()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawFrame(
            canvas = canvas,
            template = template,
            song = song,
            positionMs = positionMs,
            elapsedSec = 1.6f,
            amplitude = 0.65f,
        )
        return bmp
    }

    fun drawFrame(
        canvas: Canvas,
        template: ReelTemplate,
        song: ReelSongData,
        positionMs: Long,
        elapsedSec: Float,
        amplitude: Float,
    ) {
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        val scale = minOf(w / VIDEO_WIDTH, h / VIDEO_HEIGHT)

        canvas.save()
        canvas.scale(scale, scale)

        val effectivePos = positionMs + song.lyricsOffsetMs
        val targetIndex = findActiveLyricIndex(song.lyrics, effectivePos)
        if (lastSongId != song.id) {
            smoothActiveIndex = targetIndex.toFloat()
            lastSongId = song.id
        } else {
            smoothActiveIndex += (targetIndex - smoothActiveIndex) * 0.24f
        }

        val progress =
            if (song.durationMs > 0L) {
                (positionMs.toFloat() / song.durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }

        when (template) {
            ReelTemplate.VINYL_GLOW -> drawVinylGlow(canvas, song, elapsedSec, amplitude, progress)
            ReelTemplate.EDITORIAL_POLAROID -> drawEditorialPolaroid(canvas, song, elapsedSec, amplitude, progress)
            ReelTemplate.CINEMATIC_GLASS -> drawCinematicGlass(canvas, song, elapsedSec, amplitude, progress)
            ReelTemplate.MINIMAL_LYRICS -> drawMinimalLyrics(canvas, song, elapsedSec, amplitude, progress)
        }

        canvas.restore()
    }

    private fun drawVinylGlow(
        canvas: Canvas,
        song: ReelSongData,
        elapsedSec: Float,
        amplitude: Float,
        progress: Float,
    ) {
        val p = song.palette
        val light = song.isLightTheme
        val w = VIDEO_WIDTH.toFloat()
        val h = VIDEO_HEIGHT.toFloat()

        // Background adapts cleanly to Light or Dark Material 3 theme
        bgPaint.shader =
            if (light) {
                LinearGradient(0f, 0f, w * 0.35f, h, intArrayOf(Color.WHITE, p.pastelBgTop, p.pastelBgBottom), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            } else {
                LinearGradient(0f, 0f, w * 0.35f, h, intArrayOf(p.bgTop, p.bgBottom, Color.rgb(6, 7, 10)), floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP)
            }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Soft ambient orb behind artwork
        bgPaint.shader =
            RadialGradient(
                w * 0.5f,
                if (song.showLyrics) 470f else 720f,
                560f,
                intArrayOf(withAlpha(p.primary, if (light) 48 else 130), withAlpha(p.primary, if (light) 14 else 28), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        val primaryText = if (light) p.onLight else Color.WHITE
        val secondaryText = if (light) Color.argb(175, 30, 32, 38) else Color.argb(190, 255, 255, 255)
        val inactiveLyric = if (light) Color.argb(95, 28, 30, 36) else Color.argb(115, 255, 255, 255)
        val waveColor = if (light) p.primary else p.accent
        val trackColor = if (light) Color.argb(42, 24, 26, 32) else Color.argb(55, 255, 255, 255)

        val titleY: Float
        if (song.showCover) {
            val coverSize = if (song.showLyrics) 440f else 540f
            val coverLeft = if (song.showLyrics) 220f else 180f
            val coverTop = if (song.showLyrics) 210f else 420f
            val vinylCenterX = coverLeft + coverSize - 24f
            val vinylCenterY = coverTop + coverSize / 2f
            val vinylRadius = coverSize * 0.45f

            canvas.save()
            canvas.rotate((elapsedSec * 28f) % 360f, vinylCenterX, vinylCenterY)
            shapePaint.shader =
                RadialGradient(
                    vinylCenterX,
                    vinylCenterY,
                    vinylRadius,
                    intArrayOf(Color.rgb(38, 38, 42), Color.rgb(14, 14, 18), Color.rgb(28, 28, 34), Color.rgb(12, 12, 14)),
                    floatArrayOf(0f, 0.45f, 0.78f, 1f),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawCircle(vinylCenterX, vinylCenterY, vinylRadius, shapePaint)
            shapePaint.shader = null

            strokePaint.strokeWidth = 2f
            strokePaint.color = Color.argb(42, 255, 255, 255)
            for (f in listOf(0.53f, 0.67f, 0.80f, 0.91f)) {
                canvas.drawCircle(vinylCenterX, vinylCenterY, vinylRadius * f, strokePaint)
            }
            strokePaint.strokeWidth = 18f
            strokePaint.color = Color.argb(28, 255, 255, 255)
            val sheenR = vinylRadius * 0.76f
            canvas.drawArc(
                RectF(vinylCenterX - sheenR, vinylCenterY - sheenR, vinylCenterX + sheenR, vinylCenterY + sheenR),
                -42f,
                64f,
                false,
                strokePaint,
            )
            shapePaint.color = p.primary
            canvas.drawCircle(vinylCenterX, vinylCenterY, vinylRadius * 0.32f, shapePaint)
            shapePaint.color = Color.rgb(16, 16, 18)
            canvas.drawCircle(vinylCenterX, vinylCenterY, vinylRadius * 0.08f, shapePaint)
            canvas.restore()

            shapePaint.color = Color.argb(if (light) 44 else 120, 0, 0, 0)
            canvas.drawRoundRect(
                RectF(coverLeft + 10f, coverTop + 22f, coverLeft + coverSize + 10f, coverTop + coverSize + 22f),
                40f,
                40f,
                shapePaint,
            )
            drawRoundedArtwork(canvas, song.albumArt, RectF(coverLeft, coverTop, coverLeft + coverSize, coverTop + coverSize), 38f, p.primary)
            titleY = coverTop + coverSize + 98f
        } else {
            titleY = if (song.showLyrics) 260f else 880f
        }

        titlePaint.color = primaryText
        titlePaint.textSize = 54f
        titlePaint.textAlign = Paint.Align.CENTER
        val titleText = TextUtils.ellipsize(song.title, titlePaint, w - 160f, TextUtils.TruncateAt.END).toString()
        canvas.drawText(titleText, w / 2f, titleY, titlePaint)

        subtitlePaint.color = secondaryText
        subtitlePaint.textSize = 36f
        subtitlePaint.textAlign = Paint.Align.CENTER
        val artistText = TextUtils.ellipsize(song.artist, subtitlePaint, w - 180f, TextUtils.TruncateAt.END).toString()
        canvas.drawText(artistText, w / 2f, titleY + 56f, subtitlePaint)

        if (song.showLyrics && song.lyrics.isNotEmpty()) {
            val clipTop = titleY + 115f
            drawScrollingLyrics(
                canvas = canvas,
                lyrics = song.lyrics,
                centerY = (clipTop + 1615f) / 2f,
                clipTop = clipTop,
                clipBottom = 1615f,
                left = 100f,
                maxWidth = w - 200f,
                alignment = Layout.Alignment.ALIGN_CENTER,
                activeColor = primaryText,
                inactiveColor = inactiveLyric,
                glowColor = if (light) null else withAlpha(p.accent, 145),
                activeSize = 54f,
                inactiveSize = 42f,
            )
        } else if (song.showLyrics) {
            drawNoLyricsFallback(canvas, w / 2f, 1220f, secondaryText)
        }

        drawWaveformBars(
            canvas = canvas,
            centerX = w / 2f,
            centerY = 1730f,
            barCount = 26,
            barWidth = 10f,
            barGap = 14f,
            maxHeight = 86f,
            elapsedSec = elapsedSec,
            amplitude = amplitude,
            color = waveColor,
        )
        drawThinProgressBar(canvas, 140f, 1825f, w - 280f, 6f, progress, waveColor, trackColor)
    }

    private fun drawEditorialPolaroid(
        canvas: Canvas,
        song: ReelSongData,
        elapsedSec: Float,
        amplitude: Float,
        progress: Float,
    ) {
        val p = song.palette
        val light = song.isLightTheme
        val w = VIDEO_WIDTH.toFloat()
        val h = VIDEO_HEIGHT.toFloat()

        bgPaint.shader =
            if (light) {
                LinearGradient(0f, 0f, w, h, Color.rgb(252, 251, 249), p.pastelBgBottom, Shader.TileMode.CLAMP)
            } else {
                LinearGradient(0f, 0f, w, h, p.bgTop, p.bgBottom, Shader.TileMode.CLAMP)
            }
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        shapePaint.color = if (light) Color.argb(16, 40, 35, 30) else Color.argb(20, 255, 255, 255)
        for (i in 0 until 90) {
            val gx = ((i * 197 + 43) % VIDEO_WIDTH).toFloat()
            val gy = ((i * 353 + 89) % VIDEO_HEIGHT).toFloat()
            canvas.drawCircle(gx, gy, if (i % 3 == 0) 2.2f else 1.4f, shapePaint)
        }

        val primaryText = if (light) p.onLight else Color.WHITE
        val inactiveLyric = if (light) Color.argb(95, 28, 28, 34) else Color.argb(110, 255, 255, 255)
        val barColor = if (light) p.primary else p.accent
        val trackColor = if (light) Color.argb(42, 24, 24, 28) else Color.argb(50, 255, 255, 255)

        val lyricsTop: Float
        if (song.showCover) {
            val frameW = if (song.showLyrics) 620f else 700f
            val frameH = if (song.showLyrics) 740f else 840f
            val frameLeft = (w - frameW) / 2f
            val frameTop = if (song.showLyrics) 175f else 420f

            canvas.save()
            canvas.rotate(-2.6f, w / 2f, frameTop + frameH / 2f)

            shapePaint.color = Color.argb(if (light) 42 else 110, 15, 15, 20)
            canvas.drawRoundRect(
                RectF(frameLeft + 14f, frameTop + 26f, frameLeft + frameW + 14f, frameTop + frameH + 26f),
                18f,
                18f,
                shapePaint,
            )
            shapePaint.color = if (light) Color.rgb(255, 255, 255) else Color.rgb(28, 30, 36)
            canvas.drawRoundRect(
                RectF(frameLeft, frameTop, frameLeft + frameW, frameTop + frameH),
                16f,
                16f,
                shapePaint,
            )

            val photoMargin = 38f
            val photoSize = frameW - photoMargin * 2f
            drawRoundedArtwork(
                canvas,
                song.albumArt,
                RectF(frameLeft + photoMargin, frameTop + photoMargin, frameLeft + photoMargin + photoSize, frameTop + photoMargin + photoSize),
                10f,
                p.primary,
            )

            titlePaint.color = primaryText
            titlePaint.textSize = 40f
            titlePaint.textAlign = Paint.Align.CENTER
            val titleText = TextUtils.ellipsize(song.title, titlePaint, photoSize - 16f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(titleText, w / 2f, frameTop + photoMargin + photoSize + 64f, titlePaint)

            subtitlePaint.color = if (light) Color.argb(165, 36, 36, 42) else Color.argb(185, 255, 255, 255)
            subtitlePaint.textSize = 28f
            subtitlePaint.textAlign = Paint.Align.CENTER
            val artistText = TextUtils.ellipsize(song.artist, subtitlePaint, photoSize - 16f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(artistText, w / 2f, frameTop + photoMargin + photoSize + 108f, subtitlePaint)

            canvas.restore()
            lyricsTop = frameTop + frameH + 70f
        } else {
            val headerY = if (song.showLyrics) 260f else 880f
            titlePaint.color = primaryText
            titlePaint.textSize = 54f
            titlePaint.textAlign = Paint.Align.CENTER
            val titleText = TextUtils.ellipsize(song.title, titlePaint, w - 160f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(titleText, w / 2f, headerY, titlePaint)

            subtitlePaint.color = if (light) Color.argb(165, 36, 36, 42) else Color.argb(185, 255, 255, 255)
            subtitlePaint.textSize = 34f
            subtitlePaint.textAlign = Paint.Align.CENTER
            val artistText = TextUtils.ellipsize(song.artist, subtitlePaint, w - 180f, TextUtils.TruncateAt.END).toString()
            canvas.drawText(artistText, w / 2f, headerY + 54f, subtitlePaint)
            lyricsTop = headerY + 120f
        }

        if (song.showLyrics && song.lyrics.isNotEmpty()) {
            drawScrollingLyrics(
                canvas = canvas,
                lyrics = song.lyrics,
                centerY = (lyricsTop + 1715f) / 2f,
                clipTop = lyricsTop,
                clipBottom = 1715f,
                left = 100f,
                maxWidth = w - 200f,
                alignment = Layout.Alignment.ALIGN_CENTER,
                activeColor = primaryText,
                inactiveColor = inactiveLyric,
                glowColor = null,
                activeSize = 52f,
                inactiveSize = 40f,
            )
        } else {
            drawWaveformBars(
                canvas = canvas,
                centerX = w / 2f,
                centerY = 1560f,
                barCount = 22,
                barWidth = 10f,
                barGap = 14f,
                maxHeight = 84f,
                elapsedSec = elapsedSec,
                amplitude = amplitude,
                color = barColor,
            )
        }

        drawThinProgressBar(canvas, 160f, 1805f, w - 320f, 6f, progress, barColor, trackColor)
    }

    private fun drawCinematicGlass(
        canvas: Canvas,
        song: ReelSongData,
        elapsedSec: Float,
        amplitude: Float,
        progress: Float,
    ) {
        val p = song.palette
        val light = song.isLightTheme
        val w = VIDEO_WIDTH.toFloat()
        val h = VIDEO_HEIGHT.toFloat()

        val baseBottomColor = if (light) p.pastelBgBottom else Color.rgb(8, 10, 14)
        val baseTopColor = if (light) Color.WHITE else p.bgTop
        bgPaint.shader = LinearGradient(0f, 0f, 0f, h, baseTopColor, baseBottomColor, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        val primaryText = if (light) p.onLight else Color.WHITE
        val secondaryText = if (light) Color.argb(175, 32, 34, 42) else Color.argb(190, 255, 255, 255)
        val inactiveLyric = if (light) Color.argb(95, 28, 30, 38) else Color.argb(105, 255, 255, 255)
        val accentColor = if (light) p.primary else p.accent
        val trackColor = if (light) Color.argb(42, 24, 26, 32) else Color.argb(50, 255, 255, 255)

        val cardTop =
            if (song.showCover) {
                val artH = if (song.showLyrics) 860f else 1120f
                if (song.albumArt != null) {
                    drawCenterCropBitmap(canvas, song.albumArt, RectF(0f, 0f, w, artH))
                }
                bgPaint.shader =
                    if (light) {
                        LinearGradient(
                            0f,
                            0f,
                            0f,
                            artH + 40f,
                            intArrayOf(Color.argb(24, 255, 255, 255), Color.argb(160, Color.red(p.pastelBgTop), Color.green(p.pastelBgTop), Color.blue(p.pastelBgTop)), p.pastelBgTop),
                            floatArrayOf(0f, 0.62f, 1f),
                            Shader.TileMode.CLAMP,
                        )
                    } else {
                        LinearGradient(
                            0f,
                            0f,
                            0f,
                            artH + 40f,
                            intArrayOf(Color.argb(70, 0, 0, 0), Color.argb(120, Color.red(p.bgTop), Color.green(p.bgTop), Color.blue(p.bgTop)), Color.rgb(10, 12, 17)),
                            floatArrayOf(0f, 0.58f, 1f),
                            Shader.TileMode.CLAMP,
                        )
                    }
                canvas.drawRect(0f, 0f, w, artH + 40f, bgPaint)
                bgPaint.shader = null
                if (song.showLyrics) 740f else 1040f
            } else {
                if (song.showLyrics) 180f else 820f
            }

        // Frosted glassmorphism pill card
        val cardLeft = 72f
        val cardW = w - 144f
        val cardH = 192f
        val cardRect = RectF(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)

        shapePaint.color = if (light) Color.argb(215, 255, 255, 255) else Color.argb(155, 22, 26, 34)
        canvas.drawRoundRect(cardRect, 48f, 48f, shapePaint)
        strokePaint.strokeWidth = 2.5f
        strokePaint.color = if (light) Color.argb(45, 20, 22, 28) else Color.argb(65, 255, 255, 255)
        canvas.drawRoundRect(cardRect, 48f, 48f, strokePaint)

        val textStart =
            if (song.showCover) {
                drawRoundedArtwork(canvas, song.albumArt, RectF(cardLeft + 26f, cardTop + 26f, cardLeft + 166f, cardTop + 166f), 28f, p.primary)
                cardLeft + 194f
            } else {
                cardLeft + 40f
            }

        titlePaint.color = primaryText
        titlePaint.textSize = 40f
        titlePaint.textAlign = Paint.Align.LEFT
        val maxTextW = (cardLeft + cardW - 150f) - textStart
        val glassTitle = TextUtils.ellipsize(song.title, titlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(glassTitle, textStart, cardTop + 88f, titlePaint)

        subtitlePaint.color = secondaryText
        subtitlePaint.textSize = 30f
        subtitlePaint.textAlign = Paint.Align.LEFT
        val glassArtist = TextUtils.ellipsize(song.artist, subtitlePaint, maxTextW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(glassArtist, textStart, cardTop + 136f, subtitlePaint)

        drawWaveformBars(
            canvas = canvas,
            centerX = cardLeft + cardW - 84f,
            centerY = cardTop + cardH / 2f,
            barCount = 5,
            barWidth = 9f,
            barGap = 9f,
            maxHeight = 68f,
            elapsedSec = elapsedSec,
            amplitude = amplitude,
            color = accentColor,
        )

        if (song.showLyrics && song.lyrics.isNotEmpty()) {
            val clipTop = cardTop + cardH + 56f
            drawScrollingLyrics(
                canvas = canvas,
                lyrics = song.lyrics,
                centerY = (clipTop + 1775f) / 2f,
                clipTop = clipTop,
                clipBottom = 1775f,
                left = 86f,
                maxWidth = w - 172f,
                alignment = Layout.Alignment.ALIGN_NORMAL,
                activeColor = primaryText,
                inactiveColor = inactiveLyric,
                glowColor = if (light) null else withAlpha(p.accent, 115),
                activeSize = 60f,
                inactiveSize = 44f,
            )
        } else if (song.showLyrics) {
            drawNoLyricsFallback(canvas, w / 2f, 1380f, secondaryText)
        }

        drawThinProgressBar(canvas, 86f, 1830f, w - 172f, 6f, progress, accentColor, trackColor)
    }

    private fun drawMinimalLyrics(
        canvas: Canvas,
        song: ReelSongData,
        elapsedSec: Float,
        amplitude: Float,
        progress: Float,
    ) {
        val p = song.palette
        val light = song.isLightTheme
        val w = VIDEO_WIDTH.toFloat()
        val h = VIDEO_HEIGHT.toFloat()

        bgPaint.shader =
            if (light) {
                LinearGradient(0f, 0f, 0f, h, Color.WHITE, p.pastelBgBottom, Shader.TileMode.CLAMP)
            } else {
                LinearGradient(0f, 0f, 0f, h, p.bgTop, p.bgBottom, Shader.TileMode.CLAMP)
            }
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        val primaryText = if (light) p.onLight else Color.WHITE
        val secondaryText = if (light) Color.argb(175, 32, 34, 42) else Color.argb(185, 255, 255, 255)
        val inactiveLyric = if (light) Color.argb(90, 28, 30, 38) else Color.argb(100, 255, 255, 255)
        val barColor = if (light) p.primary else Color.WHITE
        val trackColor = if (light) Color.argb(42, 24, 26, 32) else Color.argb(55, 255, 255, 255)

        val headerTop = 155f
        val thumbSize = 116f
        val textLeft =
            if (song.showCover) {
                drawRoundedArtwork(canvas, song.albumArt, RectF(92f, headerTop, 92f + thumbSize, headerTop + thumbSize), 26f, p.primary)
                236f
            } else {
                92f
            }

        titlePaint.color = primaryText
        titlePaint.textSize = 42f
        titlePaint.textAlign = Paint.Align.LEFT
        val minTitle = TextUtils.ellipsize(song.title, titlePaint, w - textLeft - 92f, TextUtils.TruncateAt.END).toString()
        canvas.drawText(minTitle, textLeft, headerTop + 52f, titlePaint)

        subtitlePaint.color = secondaryText
        subtitlePaint.textSize = 31f
        subtitlePaint.textAlign = Paint.Align.LEFT
        val minArtist = TextUtils.ellipsize(song.artist, subtitlePaint, w - textLeft - 92f, TextUtils.TruncateAt.END).toString()
        canvas.drawText(minArtist, textLeft, headerTop + 98f, subtitlePaint)

        if (song.showLyrics && song.lyrics.isNotEmpty()) {
            drawScrollingLyrics(
                canvas = canvas,
                lyrics = song.lyrics,
                centerY = 1050f,
                clipTop = 340f,
                clipBottom = 1740f,
                left = 92f,
                maxWidth = w - 184f,
                alignment = Layout.Alignment.ALIGN_NORMAL,
                activeColor = primaryText,
                inactiveColor = inactiveLyric,
                glowColor = null,
                activeSize = 62f,
                inactiveSize = 46f,
            )
        } else {
            drawWaveformBars(
                canvas = canvas,
                centerX = w / 2f,
                centerY = 1040f,
                barCount = 24,
                barWidth = 10f,
                barGap = 14f,
                maxHeight = 100f,
                elapsedSec = elapsedSec,
                amplitude = amplitude,
                color = if (light) p.primary else p.accent,
            )
        }

        drawThinProgressBar(canvas, 92f, 1815f, w - 184f, 6f, progress, barColor, trackColor)
    }

    private fun drawScrollingLyrics(
        canvas: Canvas,
        lyrics: List<LyricsEntry>,
        centerY: Float,
        clipTop: Float,
        clipBottom: Float,
        left: Float,
        maxWidth: Float,
        alignment: Layout.Alignment,
        activeColor: Int,
        inactiveColor: Int,
        glowColor: Int?,
        activeSize: Float,
        inactiveSize: Float,
    ) {
        canvas.save()
        canvas.clipRect(0f, clipTop, VIDEO_WIDTH.toFloat(), clipBottom)

        val anchorIdx = smoothActiveIndex.toInt().coerceIn(0, lyrics.lastIndex)
        val lineSpacing = 158f
        val startIdx = (anchorIdx - 4).coerceAtLeast(0)
        val endIdx = (anchorIdx + 5).coerceAtMost(lyrics.lastIndex)

        for (i in startIdx..endIdx) {
            val text = lyrics[i].text.trim()
            if (text.isEmpty()) continue
            val delta = i - smoothActiveIndex
            val closeness = (1f - abs(delta)).coerceIn(0f, 1f)
            val y = centerY + delta * lineSpacing

            lyricPaint.textSize = inactiveSize + (activeSize - inactiveSize) * closeness
            val baseColor = blendColors(inactiveColor, activeColor, closeness)
            val edgeFade =
                when {
                    y < clipTop + 120f -> ((y - clipTop) / 120f).coerceIn(0f, 1f)
                    y > clipBottom - 120f -> ((clipBottom - y) / 120f).coerceIn(0f, 1f)
                    else -> 1f
                }
            lyricPaint.color = withAlpha(baseColor, (Color.alpha(baseColor) * edgeFade).toInt())

            if (glowColor != null && closeness > 0.35f) {
                lyricPaint.setShadowLayer(22f * closeness, 0f, 0f, withAlpha(glowColor, (Color.alpha(glowColor) * closeness).toInt()))
            } else {
                lyricPaint.clearShadowLayer()
            }

            val layout =
                StaticLayout.Builder
                    .obtain(text, 0, text.length, lyricPaint, maxWidth.toInt().coerceAtLeast(100))
                    .setAlignment(alignment)
                    .setIncludePad(false)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build()

            val popScale = 1f + 0.05f * closeness
            canvas.save()
            val pivotX = if (alignment == Layout.Alignment.ALIGN_CENTER) left + maxWidth / 2f else left
            canvas.scale(popScale, popScale, pivotX, y)
            canvas.translate(left, y - layout.height / 2f)
            layout.draw(canvas)
            canvas.restore()
        }

        lyricPaint.clearShadowLayer()
        canvas.restore()
    }

    private fun drawNoLyricsFallback(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        color: Int,
    ) {
        subtitlePaint.color = color
        subtitlePaint.textSize = 36f
        subtitlePaint.textAlign = Paint.Align.CENTER
        canvas.drawText("♪  Now Playing  ♪", centerX, centerY, subtitlePaint)
    }

    private fun drawWaveformBars(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        barCount: Int,
        barWidth: Float,
        barGap: Float,
        maxHeight: Float,
        elapsedSec: Float,
        amplitude: Float,
        color: Int,
    ) {
        val totalW = barCount * barWidth + (barCount - 1) * barGap
        var x = centerX - totalW / 2f
        val energy = 0.28f + amplitude.coerceIn(0f, 1f) * 0.72f
        shapePaint.color = color
        for (i in 0 until barCount) {
            val wave = (sin(elapsedSec * 5.2f + i * 0.65f) * 0.5f + 0.5f) * (sin(i * PI.toFloat() / (barCount - 1).coerceAtLeast(1)) * 0.75f + 0.25f)
            val barH = (12f + wave * maxHeight * energy).coerceIn(10f, maxHeight)
            val rect = RectF(x, centerY - barH / 2f, x + barWidth, centerY + barH / 2f)
            canvas.drawRoundRect(rect, barWidth / 2f, barWidth / 2f, shapePaint)
            x += barWidth + barGap
        }
    }

    private fun drawThinProgressBar(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        progress: Float,
        fillColor: Int,
        trackColor: Int,
    ) {
        val r = height / 2f
        shapePaint.color = trackColor
        canvas.drawRoundRect(RectF(left, top, left + width, top + height), r, r, shapePaint)
        shapePaint.color = fillColor
        val fillW = (width * progress.coerceIn(0f, 1f)).coerceAtLeast(height)
        canvas.drawRoundRect(RectF(left, top, left + fillW, top + height), r, r, shapePaint)
    }

    private fun drawRoundedArtwork(
        canvas: Canvas,
        bitmap: Bitmap?,
        rect: RectF,
        radius: Float,
        fallbackColor: Int,
    ) {
        canvas.save()
        val path = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
        canvas.clipPath(path)
        if (bitmap != null && !bitmap.isRecycled) {
            drawCenterCropBitmap(canvas, bitmap, rect)
        } else {
            shapePaint.color = fallbackColor
            canvas.drawRect(rect, shapePaint)
        }
        canvas.restore()
    }

    private fun drawCenterCropBitmap(
        canvas: Canvas,
        bitmap: Bitmap,
        dest: RectF,
    ) {
        val bw = bitmap.width.toFloat()
        val bh = bitmap.height.toFloat()
        if (bw <= 0f || bh <= 0f) return
        val destRatio = dest.width() / dest.height()
        val srcRatio = bw / bh
        val srcRect =
            if (srcRatio > destRatio) {
                val targetW = (bh * destRatio).toInt()
                val left = ((bw - targetW) / 2f).toInt()
                Rect(left, 0, left + targetW, bh.toInt())
            } else {
                val targetH = (bw / destRatio).toInt()
                val top = ((bh - targetH) / 2f).toInt()
                Rect(0, top, bw.toInt(), top + targetH)
            }
        canvas.drawBitmap(bitmap, srcRect, dest, imagePaint)
    }

    private fun findActiveLyricIndex(
        lyrics: List<LyricsEntry>,
        positionMs: Long,
    ): Int {
        if (lyrics.isEmpty()) return 0
        var active = 0
        for (i in lyrics.indices) {
            if (lyrics[i].time <= positionMs) {
                active = i
            } else {
                break
            }
        }
        return active
    }

    private fun withAlpha(
        color: Int,
        alpha: Int,
    ): Int = Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun blendColors(
        from: Int,
        to: Int,
        fraction: Float,
    ): Int {
        val f = fraction.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f).toInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * f).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * f).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f).toInt()
        return Color.argb(a, r, g, b)
    }
}
