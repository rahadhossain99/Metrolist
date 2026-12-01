/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.reelrecorder

import android.graphics.Bitmap
import android.graphics.Color
import com.metrolist.shared.model.LyricsEntry

enum class ReelTemplate(
    val id: String,
    val displayName: String,
    val shortName: String,
) {
    VINYL_GLOW("vinyl_glow", "Vinyl Glow", "Vinyl"),
    EDITORIAL_POLAROID("editorial_polaroid", "Editorial Polaroid", "Polaroid"),
    CINEMATIC_GLASS("cinematic_glass", "Cinematic Glass", "Glass"),
    MINIMAL_LYRICS("minimal_lyrics", "Minimal Lyrics", "Minimal"),
}

data class ReelPalette(
    val primary: Int,
    val accent: Int,
    val bgTop: Int,
    val bgBottom: Int,
    val pastelBgTop: Int,
    val pastelBgBottom: Int,
    val surfaceGlass: Int,
    val onDark: Int,
    val onLight: Int,
)

data class ReelSongData(
    val id: String,
    val title: String,
    val artist: String,
    val albumArt: Bitmap?,
    val durationMs: Long,
    val lyrics: List<LyricsEntry>,
    val lyricsOffsetMs: Int,
    val palette: ReelPalette,
    val isLightTheme: Boolean = false,
    val showLyrics: Boolean = true,
    val showCover: Boolean = true,
)

fun extractReelPalette(bitmap: Bitmap?): ReelPalette {
    if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
        return defaultReelPalette()
    }
    val scaled = Bitmap.createScaledBitmap(bitmap, 24, 24, true)
    val pixels = IntArray(24 * 24)
    scaled.getPixels(pixels, 0, 24, 0, 0, 24, 24)
    if (scaled !== bitmap) scaled.recycle()

    var bestColor = Color.rgb(0, 191, 165)
    var bestScore = -1f
    var sumR = 0L
    var sumG = 0L
    var sumB = 0L
    var count = 0
    val hsv = FloatArray(3)

    for (pixel in pixels) {
        if (Color.alpha(pixel) < 128) continue
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        sumR += r
        sumG += g
        sumB += b
        count++
        Color.RGBToHSV(r, g, b, hsv)
        val sat = hsv[1]
        val value = hsv[2]
        val score = sat * 1.6f + (1f - kotlin.math.abs(value - 0.55f)) * 0.8f
        if (score > bestScore && value > 0.16f && value < 0.94f) {
            bestScore = score
            bestColor = pixel
        }
    }

    val avgColor =
        if (count > 0) {
            Color.rgb((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
        } else {
            bestColor
        }

    val baseHsv = FloatArray(3)
    Color.colorToHSV(bestColor, baseHsv)
    val avgHsv = FloatArray(3)
    Color.colorToHSV(avgColor, avgHsv)

    val primary = Color.HSVToColor(floatArrayOf(baseHsv[0], baseHsv[1].coerceIn(0.35f, 0.85f), baseHsv[2].coerceIn(0.42f, 0.78f)))
    val accent = Color.HSVToColor(floatArrayOf((baseHsv[0] + 18f) % 360f, baseHsv[1].coerceIn(0.45f, 0.92f), 0.92f))
    val bgTop = Color.HSVToColor(floatArrayOf(baseHsv[0], (baseHsv[1] * 0.72f).coerceIn(0.22f, 0.68f), 0.24f))
    val bgBottom = Color.HSVToColor(floatArrayOf(avgHsv[0], (avgHsv[1] * 0.65f).coerceIn(0.18f, 0.58f), 0.08f))
    val pastelBgTop = Color.HSVToColor(floatArrayOf(baseHsv[0], (baseHsv[1] * 0.14f).coerceIn(0.03f, 0.12f), 0.98f))
    val pastelBgBottom = Color.HSVToColor(floatArrayOf((baseHsv[0] + 10f) % 360f, (baseHsv[1] * 0.22f).coerceIn(0.05f, 0.18f), 0.93f))
    val surfaceGlass = Color.argb(150, Color.red(bgTop), Color.green(bgTop), Color.blue(bgTop))

    return ReelPalette(
        primary = primary,
        accent = accent,
        bgTop = bgTop,
        bgBottom = bgBottom,
        pastelBgTop = pastelBgTop,
        pastelBgBottom = pastelBgBottom,
        surfaceGlass = surfaceGlass,
        onDark = Color.WHITE,
        onLight = Color.rgb(22, 23, 28),
    )
}

fun defaultReelPalette(): ReelPalette =
    ReelPalette(
        primary = Color.rgb(0, 168, 144),
        accent = Color.rgb(0, 191, 165),
        bgTop = Color.rgb(18, 48, 52),
        bgBottom = Color.rgb(9, 14, 18),
        pastelBgTop = Color.rgb(248, 250, 249),
        pastelBgBottom = Color.rgb(234, 242, 240),
        surfaceGlass = Color.argb(150, 24, 42, 48),
        onDark = Color.WHITE,
        onLight = Color.rgb(22, 23, 28),
    )
