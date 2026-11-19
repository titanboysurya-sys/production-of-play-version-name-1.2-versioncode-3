package com.ritvyom.yashoraReelgenerator.presentation.components.editor

import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize
import com.ritvyom.yashoraReelgenerator.presentation.viewmodels.MainViewModel
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.sin

private val TrackVoiceColor = Color(0xFF10B981) // Emerald Green
private val TrackVoiceBg = Color(0xFF062D24)
private val TrackMusicColor = Color(0xFF8B5CF6) // Purple
private val TrackMusicBg = Color(0xFF261244)
private val TimelineDarkCard = Color(0xFF161622)
private val TimelineBorderColor = Color(0xFF2C2C40)

/**
 * Visual Audio Timeline Component:
 * Allows users to visually see, trim (start & end handles), and adjust volume levels (0% to 200%)
 * of both individual voice-over tracks and background music files.
 */
@Composable
fun VisualAudioTimeline(
    viewModel: MainViewModel,
    scenes: List<Scene>,
    currentPlaybackTimeMs: Long,
    totalDurationSeconds: Int,
    appLanguage: String,
    onScrubTime: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onOpenAudioStudio: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val totalDurationMs = (totalDurationSeconds * 1000L).coerceAtLeast(3000L)

    // Voiceover states
    val isMasterVoiceEnabled by viewModel.isMasterVoiceEnabled.collectAsState()
    val voiceVolume by viewModel.voiceVolume.collectAsState()
    val customMasterVoicePath by viewModel.customMasterVoicePath.collectAsState()
    val customMasterVoiceName by viewModel.customMasterVoiceName.collectAsState()
    val latestMasterVoiceoverPath by viewModel.latestMasterVoiceoverPath.collectAsState()
    val voiceTrimStartMs by viewModel.voiceTrimStartMs.collectAsState()
    val voiceTrimDurationMs by viewModel.voiceTrimDurationMs.collectAsState()

    // Background music states
    val isBgMusicEnabled by viewModel.isBgMusicEnabled.collectAsState()
    val bgMusicVolume by viewModel.bgMusicVolume.collectAsState()
    val bgMusicCategory by viewModel.bgMusicCategory.collectAsState()
    val customBgMusicPath by viewModel.customBgMusicPath.collectAsState()
    val customBgMusicName by viewModel.customBgMusicName.collectAsState()
    val bgMusicTrimStartMs by viewModel.bgMusicTrimStartMs.collectAsState()

    // Active expanded track for fine-grained trimming/tuning (0 = None, 1 = Voice, 2 = Music)
    var expandedTrack by remember { mutableIntStateOf(0) }

    // Live preview player state
    var isPreviewPlaying by remember { mutableStateOf(false) }
    var previewPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            try {
                previewPlayer?.stop()
                previewPlayer?.release()
                previewPlayer = null
            } catch (e: Exception) {}
        }
    }

    // Resolving voice file
    val effectiveVoiceFile: File? = remember(customMasterVoicePath, latestMasterVoiceoverPath) {
        val path = customMasterVoicePath ?: latestMasterVoiceoverPath ?: return@remember null
        val f = File(path)
        if (f.exists() && f.length() > 44) f else null
    }

    // Voice file picker
    val voicePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val fileName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    cursor.moveToFirst()
                    cursor.getString(nameIdx)
                } ?: "Voiceover.wav"
                val dir = File(context.filesDir, "imported_voice").apply { if (!exists()) mkdirs() }
                val target = File(dir, "voice_${System.currentTimeMillis()}_$fileName")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                viewModel.setCustomMasterVoice(target.absolutePath, fileName)
                Toast.makeText(context, "Voiceover updated: $fileName".localize(appLanguage), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Failed to import voiceover".localize(appLanguage), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Music file picker
    val musicPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val fileName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    cursor.moveToFirst()
                    cursor.getString(nameIdx)
                } ?: "MusicTrack.mp3"
                val dir = File(context.filesDir, "imported_music").apply { if (!exists()) mkdirs() }
                val target = File(dir, "bgm_${System.currentTimeMillis()}_$fileName")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
                viewModel.setCustomBgMusic(target.absolutePath, fileName)
                Toast.makeText(context, "Music track updated: $fileName".localize(appLanguage), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Failed to import music".localize(appLanguage), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val playheadFraction = (currentPlaybackTimeMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("visual_audio_timeline"),
        colors = CardDefaults.cardColors(containerColor = TimelineDarkCard),
        border = BorderStroke(1.dp, TimelineBorderColor),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            // -------------------------------------------------------------
            // Header Bar: Title, Playhead Time Readout, and Preview Play/Stop
            // -------------------------------------------------------------
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(TrackVoiceColor, TrackMusicColor))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Visual Audio Timeline".localize(appLanguage),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Multi-Track Voice & Background Music".localize(appLanguage),
                            color = Color.Gray,
                            fontSize = 10.sp
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Time position indicator
                    Surface(
                        color = Color.Black.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.15f))
                    ) {
                        val curSec = currentPlaybackTimeMs / 1000f
                        val totSec = totalDurationMs / 1000f
                        Text(
                            text = String.format(Locale.US, "%02d:%04.1f / %02d:%04.1f", (curSec / 60).toInt(), curSec % 60, (totSec / 60).toInt(), totSec % 60),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Audio Studio Launcher Button
                    if (onOpenAudioStudio != null) {
                        IconButton(
                            onClick = onOpenAudioStudio,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.08f))
                                .testTag("btn_open_audio_studio")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Studio",
                                tint = Color.LightGray,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // -------------------------------------------------------------
            // Time Ruler with Playhead Scrubber Bar
            // -------------------------------------------------------------
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF0D0D14))
                    .pointerInput(totalDurationMs) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                            onScrubTime((frac * totalDurationMs).toLong())
                        }
                    }
                    .pointerInput(totalDurationMs) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                            onScrubTime((frac * totalDurationMs).toLong())
                        }
                    }
            ) {
                // Time ticks
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val numTicks = 8
                    for (i in 0..numTicks) {
                        val x = (w / numTicks) * i
                        drawLine(
                            color = Color.White.copy(alpha = 0.2f),
                            start = Offset(x, size.height * 0.4f),
                            end = Offset(x, size.height),
                            strokeWidth = 1.dp.toPx()
                        )
                    }

                    // Playhead indicator
                    val playheadX = w * playheadFraction
                    drawLine(
                        color = Color(0xFFFF4081),
                        start = Offset(playheadX, 0f),
                        end = Offset(playheadX, size.height),
                        strokeWidth = 2.5.dp.toPx()
                    )
                    drawCircle(
                        color = Color(0xFFFF4081),
                        radius = 4.dp.toPx(),
                        center = Offset(playheadX, size.height / 2)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // =============================================================
            // TRACK 1: 🎙️ VOICEOVER TRACK (Interactive Waveform & Trim)
            // =============================================================
            val effectiveVoiceDurationMs = if (voiceTrimDurationMs > 0) voiceTrimDurationMs else totalDurationMs
            val voiceStartFraction = (voiceTrimStartMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 0.95f)
            val voiceWidthFraction = (effectiveVoiceDurationMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0.05f, 1f - voiceStartFraction)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(TrackVoiceBg.copy(alpha = 0.5f))
                    .border(
                        1.dp,
                        if (expandedTrack == 1) TrackVoiceColor else TrackVoiceColor.copy(alpha = 0.3f),
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { expandedTrack = if (expandedTrack == 1) 0 else 1 }
                    .padding(8.dp)
            ) {
                // Track 1 Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = null,
                            tint = if (isMasterVoiceEnabled) TrackVoiceColor else Color.Gray,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Voice-over Track".localize(appLanguage),
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        // Active status pill
                        Surface(
                            color = if (isMasterVoiceEnabled) TrackVoiceColor.copy(alpha = 0.2f) else Color.Red.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = if (isMasterVoiceEnabled) "ON (${(voiceVolume * 100).toInt()}%)" else "MUTED",
                                color = if (isMasterVoiceEnabled) TrackVoiceColor else Color(0xFFEF4444),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Quick Mute Button
                        IconButton(
                            onClick = { viewModel.setMasterVoiceEnabled(!isMasterVoiceEnabled) },
                            modifier = Modifier.size(28.dp).testTag("btn_mute_voice")
                        ) {
                            Icon(
                                imageVector = if (isMasterVoiceEnabled && voiceVolume > 0f) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                                contentDescription = "Mute Voice",
                                tint = if (isMasterVoiceEnabled) TrackVoiceColor else Color.Gray,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        // Expand/Collapse Indicator
                        Icon(
                            imageVector = if (expandedTrack == 1) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = Color.LightGray,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Voiceover Waveform Canvas
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF041813))
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val barsCount = 60
                        val barW = (w / barsCount) * 0.7f
                        val gap = (w / barsCount) * 0.3f

                        val startX = w * voiceStartFraction
                        val trackW = w * voiceWidthFraction

                        // Background highlight for active voice range
                        drawRoundRect(
                            color = TrackVoiceColor.copy(alpha = if (isMasterVoiceEnabled) 0.15f else 0.05f),
                            topLeft = Offset(startX, 0f),
                            size = Size(trackW, h),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )

                        // Draw voice waveform bars
                        for (i in 0 until barsCount) {
                            val x = i * (barW + gap)
                            val inTrimRange = x >= startX && x <= (startX + trackW)
                            // Simulated audio amplitude peaks based on position and scene boundaries
                            val normX = i.toFloat() / barsCount.toFloat()
                            val ampFactor = (0.25f + 0.65f * kotlin.math.abs(sin(normX * 18.0) * sin(normX * 5.0 + 1.2))).toFloat()
                            val barH = (h * 0.85f * ampFactor).coerceAtLeast(3.dp.toPx())
                            val barColor = if (!isMasterVoiceEnabled) {
                                Color.Gray.copy(alpha = 0.3f)
                            } else if (inTrimRange) {
                                TrackVoiceColor.copy(alpha = (0.5f + 0.5f * (voiceVolume.coerceIn(0.2f, 1.5f) / 1.5f)))
                            } else {
                                TrackVoiceColor.copy(alpha = 0.2f)
                            }

                            drawRoundRect(
                                color = barColor,
                                topLeft = Offset(x, (h - barH) / 2),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            )
                        }

                        // Start & End Trim Handles
                        if (isMasterVoiceEnabled) {
                            // Left handle
                            drawLine(
                                color = Color.White,
                                start = Offset(startX, 0f),
                                end = Offset(startX, h),
                                strokeWidth = 2.dp.toPx()
                            )
                            // Right handle
                            val endX = startX + trackW
                            drawLine(
                                color = Color.White,
                                start = Offset(endX, 0f),
                                end = Offset(endX, h),
                                strokeWidth = 2.dp.toPx()
                            )
                        }

                        // Synchronized Playhead line
                        val playheadX = w * playheadFraction
                        drawLine(
                            color = Color(0xFFFF4081),
                            start = Offset(playheadX, 0f),
                            end = Offset(playheadX, h),
                            strokeWidth = 2.dp.toPx()
                        )
                    }

                    // Trim readout overlay
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(Locale.US, "Start: %.1fs", voiceTrimStartMs / 1000f),
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 8.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = String.format(Locale.US, "Dur: %.1fs", effectiveVoiceDurationMs / 1000f),
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 8.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                // Expanded Controls for Voiceover (Volume Slider & Trim Steppers)
                AnimatedVisibility(
                    visible = expandedTrack == 1,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    ) {
                        // Volume Slider (0% to 200%)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Volume".localize(appLanguage) + ": ${(voiceVolume * 100).toInt()}%",
                                color = Color.White,
                                fontSize = 11.sp,
                                modifier = Modifier.width(90.dp)
                            )
                            Slider(
                                value = voiceVolume,
                                onValueChange = { viewModel.setMasterVoiceVolume(it) },
                                valueRange = 0f..2f,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("slider_voice_volume"),
                                colors = SliderDefaults.colors(
                                    thumbColor = TrackVoiceColor,
                                    activeTrackColor = TrackVoiceColor
                                )
                            )
                        }

                        // Trim Start Offset Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Start Trim".localize(appLanguage) + ": ${String.format(Locale.US, "%.1fs", voiceTrimStartMs / 1000f)}",
                                color = Color.LightGray,
                                fontSize = 11.sp
                            )
                            Row {
                                OutlinedButton(
                                    onClick = {
                                        val newStart = (voiceTrimStartMs - 500L).coerceAtLeast(0L)
                                        viewModel.updateVoiceTrim(newStart, voiceTrimDurationMs)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("-0.5s", fontSize = 10.sp, color = TrackVoiceColor)
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                OutlinedButton(
                                    onClick = {
                                        val newStart = (voiceTrimStartMs + 500L).coerceAtMost(totalDurationMs - 1000L)
                                        viewModel.updateVoiceTrim(newStart, voiceTrimDurationMs)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("+0.5s", fontSize = 10.sp, color = TrackVoiceColor)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                OutlinedButton(
                                    onClick = { viewModel.updateVoiceTrim(0L, 0L) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("Reset".localize(appLanguage), fontSize = 10.sp, color = Color.Gray)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // Import Custom Voice File Button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = (customMasterVoiceName ?: "Full Project Voiceover").take(25),
                                color = Color.Gray,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            OutlinedButton(
                                onClick = { voicePickerLauncher.launch("audio/*") },
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(13.dp), tint = TrackVoiceColor)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Import Voice File".localize(appLanguage), fontSize = 10.5.sp, color = Color.White)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // =============================================================
            // TRACK 2: 🎵 BACKGROUND MUSIC TRACK (Interactive Waveform & Trim)
            // =============================================================
            val bgMusicStartFraction = (bgMusicTrimStartMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 0.95f)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(TrackMusicBg.copy(alpha = 0.5f))
                    .border(
                        1.dp,
                        if (expandedTrack == 2) TrackMusicColor else TrackMusicColor.copy(alpha = 0.3f),
                        RoundedCornerShape(10.dp)
                    )
                    .clickable { expandedTrack = if (expandedTrack == 2) 0 else 2 }
                    .padding(8.dp)
            ) {
                // Track 2 Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = if (isBgMusicEnabled) TrackMusicColor else Color.Gray,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = (customBgMusicName ?: "BG Music: $bgMusicCategory").take(22),
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = if (isBgMusicEnabled) TrackMusicColor.copy(alpha = 0.2f) else Color.Red.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(4.dp)
                        ) {
                            Text(
                                text = if (isBgMusicEnabled) "ON (${(bgMusicVolume * 100).toInt()}%)" else "MUTED",
                                color = if (isBgMusicEnabled) TrackMusicColor else Color(0xFFEF4444),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Quick Mute Button
                        IconButton(
                            onClick = { viewModel.setBgMusicEnabled(!isBgMusicEnabled) },
                            modifier = Modifier.size(28.dp).testTag("btn_mute_music")
                        ) {
                            Icon(
                                imageVector = if (isBgMusicEnabled && bgMusicVolume > 0f) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                                contentDescription = "Mute Music",
                                tint = if (isBgMusicEnabled) TrackMusicColor else Color.Gray,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        // Expand/Collapse Indicator
                        Icon(
                            imageVector = if (expandedTrack == 2) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = Color.LightGray,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Music Waveform Canvas
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF140822))
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val barsCount = 60
                        val barW = (w / barsCount) * 0.7f
                        val gap = (w / barsCount) * 0.3f

                        val startX = w * bgMusicStartFraction

                        // Background highlight for music track
                        drawRoundRect(
                            color = TrackMusicColor.copy(alpha = if (isBgMusicEnabled) 0.15f else 0.05f),
                            topLeft = Offset(startX, 0f),
                            size = Size(w - startX, h),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )

                        // Draw music waveform bars
                        for (i in 0 until barsCount) {
                            val x = i * (barW + gap)
                            val inActiveRange = x >= startX
                            val normX = i.toFloat() / barsCount.toFloat()
                            val ampFactor = (0.3f + 0.6f * kotlin.math.abs(sin(normX * 12.0) * sin(normX * 7.5 + 2.0))).toFloat()
                            val barH = (h * 0.8f * ampFactor).coerceAtLeast(3.dp.toPx())
                            val barColor = if (!isBgMusicEnabled) {
                                Color.Gray.copy(alpha = 0.3f)
                            } else if (inActiveRange) {
                                TrackMusicColor.copy(alpha = (0.5f + 0.5f * (bgMusicVolume.coerceIn(0.2f, 1.5f) / 1.5f)))
                            } else {
                                TrackMusicColor.copy(alpha = 0.2f)
                            }

                            drawRoundRect(
                                color = barColor,
                                topLeft = Offset(x, (h - barH) / 2),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            )
                        }

                        // Music Start Trim Handle
                        if (isBgMusicEnabled) {
                            drawLine(
                                color = Color.White,
                                start = Offset(startX, 0f),
                                end = Offset(startX, h),
                                strokeWidth = 2.dp.toPx()
                            )
                        }

                        // Synchronized Playhead line
                        val playheadX = w * playheadFraction
                        drawLine(
                            color = Color(0xFFFF4081),
                            start = Offset(playheadX, 0f),
                            end = Offset(playheadX, h),
                            strokeWidth = 2.dp.toPx()
                        )
                    }

                    // Trim readout overlay
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(Locale.US, "Start: %.1fs", bgMusicTrimStartMs / 1000f),
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 8.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Loop across video".localize(appLanguage),
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 8.5.sp
                        )
                    }
                }

                // Expanded Controls for BG Music (Volume Slider & Trim Steppers)
                AnimatedVisibility(
                    visible = expandedTrack == 2,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    ) {
                        // Volume Slider (0% to 200%)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Volume".localize(appLanguage) + ": ${(bgMusicVolume * 100).toInt()}%",
                                color = Color.White,
                                fontSize = 11.sp,
                                modifier = Modifier.width(90.dp)
                            )
                            Slider(
                                value = bgMusicVolume,
                                onValueChange = { viewModel.setBgMusicVolume(it) },
                                valueRange = 0f..2f,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("slider_music_volume"),
                                colors = SliderDefaults.colors(
                                    thumbColor = TrackMusicColor,
                                    activeTrackColor = TrackMusicColor
                                )
                            )
                        }

                        // Music Start Trim Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Start Offset".localize(appLanguage) + ": ${String.format(Locale.US, "%.1fs", bgMusicTrimStartMs / 1000f)}",
                                color = Color.LightGray,
                                fontSize = 11.sp
                            )
                            Row {
                                OutlinedButton(
                                    onClick = {
                                        val newStart = (bgMusicTrimStartMs - 1000L).coerceAtLeast(0L)
                                        viewModel.updateBgMusicTrim(newStart, 0L)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("-1.0s", fontSize = 10.sp, color = TrackMusicColor)
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                OutlinedButton(
                                    onClick = {
                                        val newStart = bgMusicTrimStartMs + 1000L
                                        viewModel.updateBgMusicTrim(newStart, 0L)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("+1.0s", fontSize = 10.sp, color = TrackMusicColor)
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                OutlinedButton(
                                    onClick = { viewModel.updateBgMusicTrim(0L, 0L) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text("Reset".localize(appLanguage), fontSize = 10.sp, color = Color.Gray)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // Import Custom Background Music Button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = (customBgMusicName ?: "Default Category: $bgMusicCategory").take(25),
                                color = Color.Gray,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            OutlinedButton(
                                onClick = { musicPickerLauncher.launch("audio/*") },
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(13.dp), tint = TrackMusicColor)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Import Music File".localize(appLanguage), fontSize = 10.5.sp, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}
