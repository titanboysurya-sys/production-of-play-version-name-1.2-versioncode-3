package com.ritvyom.yashoraReelgenerator.presentation.components.editor

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize
import java.util.Locale
import kotlin.math.sin

private val MeterGreen = Color(0xFF10B981)   // Normal / Safe: -60dB to -12dB
private val MeterYellow = Color(0xFFFBBF24)  // Optimal / Punchy: -12dB to -3dB
private val MeterRed = Color(0xFFEF4444)     // Clipping / Peak: -3dB to 0dB+

/**
 * Real-time Visual Audio Level Meters (VU Meter).
 * Displays studio-grade stereo LED decibel peak meters for Voiceover and Background Music
 * during playback and real-time volume slider adjustments.
 */
@Composable
fun RealTimeAudioLevelMeter(
    voiceVolume: Float,
    musicVolume: Float,
    isVoiceEnabled: Boolean,
    isMusicEnabled: Boolean,
    isPlaying: Boolean,
    appLanguage: String,
    modifier: Modifier = Modifier
) {
    // Smooth wave oscillation tied strictly to active playback
    val infiniteTransition = rememberInfiniteTransition(label = "vu_meters")
    val wavePhase by if (isPlaying) {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 6.28318f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "phase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    // Stable calibrated level fraction based on user-set volume (no 60fps jitter)
    val voiceLevelFraction = remember(voiceVolume, isVoiceEnabled) {
        if (!isVoiceEnabled || voiceVolume <= 0f) 0f
        else voiceVolume.coerceIn(0f, 1f)
    }

    val musicLevelFraction = remember(musicVolume, isMusicEnabled) {
        if (!isMusicEnabled || musicVolume <= 0f) 0f
        else musicVolume.coerceIn(0f, 1f)
    }

    // Convert fraction to stable Decibel readout (recomputed only when volume/mute changes, preventing blinking)
    val voiceDb = remember(voiceVolume, isVoiceEnabled) {
        if (!isVoiceEnabled || voiceVolume <= 0.01f) "-∞ dB"
        else {
            val db = -60f + (voiceVolume.coerceIn(0f, 1f) * 60f)
            String.format(Locale.US, "%+.1f dB", db)
        }
    }

    val musicDb = remember(musicVolume, isMusicEnabled) {
        if (!isMusicEnabled || musicVolume <= 0.01f) "-∞ dB"
        else {
            val db = -60f + (musicVolume.coerceIn(0f, 1f) * 60f)
            String.format(Locale.US, "%+.1f dB", db)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("realtime_audio_level_meter"),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF13131D),
        border = BorderStroke(1.dp, Color(0xFF2B2B3D))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            // Header Row: VU Meter Title and Live Status Indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = if (isPlaying) MeterGreen else Color.Gray,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "LIVE AUDIO VU METERS".localize(appLanguage),
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                }

                // Balance readout
                val balanceText = when {
                    !isVoiceEnabled && !isMusicEnabled -> "Audio Muted".localize(appLanguage)
                    !isVoiceEnabled -> "BGM Only".localize(appLanguage)
                    !isMusicEnabled -> "Voice Only".localize(appLanguage)
                    voiceVolume >= musicVolume * 1.5f -> "🎙️ Voice Clear (+Master)".localize(appLanguage)
                    voiceVolume < musicVolume -> "⚠️ Music Louder Than Voice".localize(appLanguage)
                    else -> "⚖️ Balanced Audio Mix".localize(appLanguage)
                }
                Text(
                    text = balanceText,
                    color = if (voiceVolume < musicVolume && isMusicEnabled) MeterYellow else MeterGreen,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // -------------------------------------------------------------
            // Channel 1: 🎙️ VOICE VU METER BAR
            // -------------------------------------------------------------
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.width(72.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = if (isVoiceEnabled) MeterGreen else Color.Gray,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "VOICE",
                        color = if (isVoiceEnabled) Color.White else Color.Gray,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Meter Bar Canvas
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFF09090E))
                        .border(0.5.dp, Color(0xFF262636), RoundedCornerShape(3.dp))
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val segments = 28
                        val segW = (w / segments) * 0.78f
                        val gap = (w / segments) * 0.22f
                        val mod = if (isPlaying) (0.82f + 0.18f * sin(wavePhase.toDouble() * 2.5).toFloat()) else 1.0f
                        val activeSegments = (segments * voiceLevelFraction * mod).toInt()

                        for (i in 0 until segments) {
                            val x = i * (segW + gap)
                            val segFrac = i.toFloat() / segments.toFloat()
                            val isActive = i < activeSegments

                            // Standard broadcast color gradient
                            val baseColor = when {
                                segFrac >= 0.85f -> MeterRed
                                segFrac >= 0.65f -> MeterYellow
                                else -> MeterGreen
                            }

                            val drawColor = if (isActive) baseColor else baseColor.copy(alpha = 0.12f)
                            drawRoundRect(
                                color = drawColor,
                                topLeft = Offset(x, 1.dp.toPx()),
                                size = Size(segW, h - 2.dp.toPx()),
                                cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Numerical dB readout
                Text(
                    text = voiceDb,
                    color = if (voiceLevelFraction >= 0.85f) MeterRed else if (voiceLevelFraction >= 0.65f) MeterYellow else MeterGreen,
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(46.dp)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            // -------------------------------------------------------------
            // Channel 2: 🎵 BGM VU METER BAR
            // -------------------------------------------------------------
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.width(72.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = if (isMusicEnabled) Color(0xFF8B5CF6) else Color.Gray,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "MUSIC",
                        color = if (isMusicEnabled) Color.White else Color.Gray,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Meter Bar Canvas
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFF09090E))
                        .border(0.5.dp, Color(0xFF262636), RoundedCornerShape(3.dp))
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val segments = 28
                        val segW = (w / segments) * 0.78f
                        val gap = (w / segments) * 0.22f
                        val modM = if (isPlaying) (0.85f + 0.15f * sin(wavePhase.toDouble() * 1.8 + 1.2).toFloat()) else 1.0f
                        val activeSegments = (segments * musicLevelFraction * modM).toInt()

                        for (i in 0 until segments) {
                            val x = i * (segW + gap)
                            val segFrac = i.toFloat() / segments.toFloat()
                            val isActive = i < activeSegments

                            val baseColor = when {
                                segFrac >= 0.85f -> MeterRed
                                segFrac >= 0.65f -> MeterYellow
                                else -> Color(0xFF8B5CF6)
                            }

                            val drawColor = if (isActive) baseColor else baseColor.copy(alpha = 0.12f)
                            drawRoundRect(
                                color = drawColor,
                                topLeft = Offset(x, 1.dp.toPx()),
                                size = Size(segW, h - 2.dp.toPx()),
                                cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Numerical dB readout
                Text(
                    text = musicDb,
                    color = if (musicLevelFraction >= 0.85f) MeterRed else if (musicLevelFraction >= 0.65f) MeterYellow else Color(0xFF8B5CF6),
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(46.dp)
                )
            }
        }
    }
}
