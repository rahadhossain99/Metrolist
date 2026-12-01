/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.reelrecorder

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.viewmodels.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
fun ReelRecorderOverlay(
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageLoader: ImageLoader = koinInject()
    val scope = rememberCoroutineScope()

    val uiState by viewModel.uiState.collectAsState()
    val currentPosition by viewModel.currentPosition.collectAsState()
    val currentSong = uiState.currentSong

    val recorder = remember { ReelVideoRecorder(context.applicationContext) }
    val recorderState by recorder.state.collectAsState()

    var selectedTemplate by remember { mutableStateOf(ReelTemplate.VINYL_GLOW) }
    var showTemplatePicker by remember { mutableStateOf(false) }
    var loadedArtwork by remember { mutableStateOf<Bitmap?>(null) }
    var loadedPalette by remember { mutableStateOf(defaultReelPalette()) }
    var recordingSongId by remember { mutableStateOf<String?>(null) }

    // Load album artwork & palette whenever song changes
    LaunchedEffect(currentSong?.id, currentSong?.displayThumbnail) {
        val url = currentSong?.displayThumbnail ?: currentSong?.thumbnail
        if (url.isNullOrBlank()) {
            loadedArtwork = null
            loadedPalette = defaultReelPalette()
        } else {
            val bmp =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val req =
                            ImageRequest
                                .Builder(context)
                                .data(url)
                                .size(720, 720)
                                .allowHardware(false)
                                .crossfade(false)
                                .build()
                        imageLoader.execute(req).image?.toBitmap()
                    }.getOrNull()
                }
            loadedArtwork = bmp
            loadedPalette = withContext(Dispatchers.Default) { extractReelPalette(bmp) }
        }
    }

    // Auto-stop if track changes mid-recording
    LaunchedEffect(currentSong?.id) {
        if (recorderState is ReelRecorderState.Recording && recordingSongId != null && currentSong?.id != recordingSongId) {
            recorder.stopRecording()
        }
    }

    // Auto-stop if playback naturally finishes near end of track
    LaunchedEffect(uiState.isPlaying, currentPosition, uiState.duration) {
        if (recorderState is ReelRecorderState.Recording && !uiState.isPlaying && uiState.duration > 0L && currentPosition >= uiState.duration - 600L) {
            recorder.stopRecording()
        }
    }

    // Cleanly release resources on teardown without touching playback
    DisposableEffect(Unit) {
        onDispose {
            recorder.discardAndReset()
        }
    }

    val latestSongData =
        rememberUpdatedState(
            currentSong?.let { song ->
                ReelSongData(
                    id = song.id,
                    title = song.title,
                    artist = song.artists.joinToString(", ") { it.displayName }.ifBlank { "Aura Music" },
                    albumArt = loadedArtwork,
                    durationMs = uiState.duration,
                    lyrics = uiState.lyrics,
                    lyricsOffsetMs = uiState.lyricsOffsetMs,
                    palette = loadedPalette,
                )
            },
        )
    val latestPositionMs = rememberUpdatedState(currentPosition)

    fun startFreshRecording() {
        val song = latestSongData.value ?: return
        showTemplatePicker = false
        recordingSongId = song.id
        recorder.startRecording(
            template = selectedTemplate,
            songProvider = { latestSongData.value },
            positionMsProvider = { latestPositionMs.value },
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 12.dp, start = 12.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (val st = recorderState) {
                is ReelRecorderState.Idle,
                is ReelRecorderState.Error,
                -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // Card style toggle chip
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.42f),
                            modifier =
                                Modifier
                                    .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                                    .clip(CircleShape)
                                    .clickable { showTemplatePicker = !showTemplatePicker },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = StyleCardIcon,
                                    contentDescription = "Card style",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = selectedTemplate.shortName,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        // Record Reel entry button
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f),
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = currentSong != null) { startFreshRecording() },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = ReelCamIcon,
                                    contentDescription = "Record Reel",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Reel",
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }

                    if (st is ReelRecorderState.Error) {
                        Text(
                            text = st.message,
                            color = Color(0xFFFF8A80),
                            fontSize = 11.sp,
                            modifier =
                                Modifier
                                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }

                is ReelRecorderState.Recording -> {
                    val pulse =
                        rememberInfiniteTransition(label = "recPulse").animateFloat(
                            initialValue = 0.35f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                            label = "recAlpha",
                        )
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.62f),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(10.dp)
                                        .alpha(pulse.value)
                                        .background(Color(0xFFFF3B30), CircleShape),
                            )
                            Text(
                                text = "REC  ${formatTimer(st.elapsedMs)}",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Surface(
                                shape = CircleShape,
                                color = Color(0xFFFF3B30),
                                modifier =
                                    Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .clickable { recorder.stopRecording() },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = StopIcon,
                                        contentDescription = "Stop",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                is ReelRecorderState.Finalizing -> {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.62f),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                            Text(
                                text = "Finishing...",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                is ReelRecorderState.Ready -> {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.68f),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = formatTimer(st.durationMs),
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            // Download / Save to gallery
                            PillActionButton(
                                icon = DownloadIcon,
                                contentDescription = "Save to Gallery",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.primary,
                            ) {
                                scope.launch {
                                    val savedUri =
                                        withContext(Dispatchers.IO) {
                                            recorder.saveToGallery(
                                                file = st.file,
                                                songTitle = latestSongData.value?.title ?: "Aura_Reel",
                                                durationMs = st.durationMs,
                                            )
                                        }
                                    Toast
                                        .makeText(
                                            context,
                                            if (savedUri != null) "Saved to Movies/Aura Music" else "Could not save video",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                }
                            }
                            // Re-record
                            PillActionButton(
                                icon = RefreshIcon,
                                contentDescription = "Re-record",
                                tint = Color.White,
                                containerColor = Color.White.copy(alpha = 0.16f),
                            ) {
                                startFreshRecording()
                            }
                            // Switch card style
                            PillActionButton(
                                icon = StyleCardIcon,
                                contentDescription = "Switch Card",
                                tint = Color.White,
                                containerColor = Color.White.copy(alpha = 0.16f),
                            ) {
                                showTemplatePicker = !showTemplatePicker
                            }
                            // Discard / Close
                            PillActionButton(
                                icon = CloseIcon,
                                contentDescription = "Discard",
                                tint = Color.White,
                                containerColor = Color.White.copy(alpha = 0.12f),
                            ) {
                                showTemplatePicker = false
                                recorder.discardAndReset()
                            }
                        }
                    }
                }

                is ReelRecorderState.Saved -> {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.68f),
                        modifier = Modifier.border(1.dp, Color(0xFF69F0AE).copy(alpha = 0.45f), CircleShape),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Saved",
                                color = Color(0xFF69F0AE),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            PillActionButton(
                                icon = ShareIcon,
                                contentDescription = "Share Reel",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                containerColor = MaterialTheme.colorScheme.primary,
                            ) {
                                recorder.shareVideo(st.uri)
                            }
                            PillActionButton(
                                icon = RefreshIcon,
                                contentDescription = "Re-record",
                                tint = Color.White,
                                containerColor = Color.White.copy(alpha = 0.16f),
                            ) {
                                startFreshRecording()
                            }
                            PillActionButton(
                                icon = CloseIcon,
                                contentDescription = "Close",
                                tint = Color.White,
                                containerColor = Color.White.copy(alpha = 0.12f),
                            ) {
                                showTemplatePicker = false
                                recorder.discardAndReset()
                            }
                        }
                    }
                }
            }

            // Expandable Card Style Switcher
            AnimatedVisibility(
                visible = showTemplatePicker && recorderState !is ReelRecorderState.Recording,
                enter = fadeIn(tween(180)) + slideInVertically { -it / 2 },
                exit = fadeOut(tween(150)) + slideOutVertically { -it / 2 },
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Black.copy(alpha = 0.72f),
                    modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(18.dp)),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ReelTemplate.entries.forEach { tpl ->
                            val active = tpl == selectedTemplate
                            Surface(
                                shape = CircleShape,
                                color =
                                    if (active) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White.copy(alpha = 0.12f)
                                    },
                                modifier =
                                    Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            selectedTemplate = tpl
                                            showTemplatePicker = false
                                        },
                            ) {
                                Text(
                                    text = tpl.displayName,
                                    color = if (active) MaterialTheme.colorScheme.onPrimary else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PillActionButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    containerColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        modifier =
            Modifier
                .size(30.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun formatTimer(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
}

private val ReelCamIcon: ImageVector by lazy {
    ImageVector
        .Builder("ReelCam", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White)) {
            moveTo(17f, 10.5f)
            verticalLineTo(7f)
            curveTo(17f, 6.45f, 16.55f, 6f, 16f, 6f)
            horizontalLineTo(4f)
            curveTo(3.45f, 6f, 3f, 6.45f, 3f, 7f)
            verticalLineTo(17f)
            curveTo(3f, 17.55f, 3.45f, 18f, 4f, 18f)
            horizontalLineTo(16f)
            curveTo(16.55f, 18f, 17f, 17.55f, 17f, 17f)
            verticalLineTo(13.5f)
            lineTo(21f, 17.5f)
            verticalLineTo(6.5f)
            close()
        }.build()
}

private val StopIcon: ImageVector by lazy {
    ImageVector
        .Builder("Stop", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White)) {
            moveTo(6f, 6f)
            horizontalLineTo(18f)
            verticalLineTo(18f)
            horizontalLineTo(6f)
            close()
        }.build()
}

private val DownloadIcon: ImageVector by lazy {
    ImageVector
        .Builder("Download", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White)) {
            moveTo(5f, 20f)
            horizontalLineTo(19f)
            verticalLineTo(18f)
            horizontalLineTo(5f)
            close()
            moveTo(19f, 9f)
            horizontalLineTo(15f)
            verticalLineTo(3f)
            horizontalLineTo(9f)
            verticalLineTo(9f)
            horizontalLineTo(5f)
            lineTo(12f, 16f)
            close()
        }.build()
}

private val ShareIcon: ImageVector by lazy {
    ImageVector
        .Builder("Share", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White)) {
            moveTo(18f, 16.08f)
            curveTo(17.24f, 16.08f, 16.56f, 16.38f, 16.04f, 16.85f)
            lineTo(8.91f, 12.7f)
            curveTo(8.96f, 12.47f, 9f, 12.24f, 9f, 12f)
            curveTo(9f, 11.76f, 8.96f, 11.53f, 8.91f, 11.3f)
            lineTo(15.96f, 7.19f)
            curveTo(16.5f, 7.69f, 17.21f, 8f, 18f, 8f)
            curveTo(19.66f, 8f, 21f, 6.66f, 21f, 5f)
            curveTo(21f, 3.34f, 19.66f, 2f, 18f, 2f)
            curveTo(16.34f, 2f, 15f, 3.34f, 15f, 5f)
            curveTo(15f, 5.24f, 15.04f, 5.47f, 15.09f, 5.7f)
            lineTo(8.04f, 9.81f)
            curveTo(7.5f, 9.31f, 6.79f, 9f, 6f, 9f)
            curveTo(4.34f, 9f, 3f, 10.34f, 3f, 12f)
            curveTo(3f, 13.66f, 4.34f, 15f, 6f, 15f)
            curveTo(6.79f, 15f, 7.5f, 14.69f, 8.04f, 14.19f)
            lineTo(15.16f, 18.35f)
            curveTo(15.11f, 18.56f, 15.08f, 18.78f, 15.08f, 19f)
            curveTo(15.08f, 20.61f, 16.39f, 21.92f, 18f, 21.92f)
            curveTo(19.61f, 21.92f, 20.92f, 20.61f, 20.92f, 19f)
            curveTo(20.92f, 17.39f, 19.61f, 16.08f, 18f, 16.08f)
            close()
        }.build()
}

private val RefreshIcon: ImageVector by lazy {
    ImageVector
        .Builder("Refresh", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White)) {
            moveTo(17.65f, 6.35f)
            curveTo(16.2f, 4.9f, 14.21f, 4f, 12f, 4f)
            curveTo(7.58f, 4f, 4.01f, 7.58f, 4.01f, 12f)
            curveTo(4.01f, 16.42f, 7.58f, 20f, 12f, 20f)
            curveTo(15.73f, 20f, 18.84f, 17.45f, 19.73f, 14f)
            horizontalLineTo(17.65f)
            curveTo(16.83f, 16.33f, 14.61f, 18f, 12f, 18f)
            curveTo(8.69f, 18f, 6f, 15.31f, 6f, 12f)
            curveTo(6f, 8.69f, 8.69f, 6f, 12f, 6f)
            curveTo(13.66f, 6f, 15.14f, 6.69f, 16.22f, 7.78f)
            lineTo(13f, 11f)
            horizontalLineTo(20f)
            verticalLineTo(4f)
            close()
        }.build()
}

private val StyleCardIcon: ImageVector by lazy {
    ImageVector
        .Builder("StyleCard", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White)) {
            moveTo(12f, 2f)
            lineTo(14.5f, 9.5f)
            lineTo(22f, 12f)
            lineTo(14.5f, 14.5f)
            lineTo(12f, 22f)
            lineTo(9.5f, 14.5f)
            lineTo(2f, 12f)
            lineTo(9.5f, 9.5f)
            close()
        }.build()
}

private val CloseIcon: ImageVector by lazy {
    ImageVector
        .Builder("Close", 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.White)) {
            moveTo(19f, 6.41f)
            lineTo(17.59f, 5f)
            lineTo(12f, 10.59f)
            lineTo(6.41f, 5f)
            lineTo(5f, 6.41f)
            lineTo(10.59f, 12f)
            lineTo(5f, 17.59f)
            lineTo(6.41f, 19f)
            lineTo(12f, 13.41f)
            lineTo(17.59f, 19f)
            lineTo(19f, 17.59f)
            lineTo(13.41f, 12f)
            close()
        }.build()
}
