package com.ritvyom.yashoraReelgenerator.presentation.components.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.ritvyom.yashoraReelgenerator.presentation.utils.Media3TransitionEngine
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Real-time Jetpack Compose visual renderer for scene transitions.
 * Directly mirrors the export behavior of [com.ritvyom.yashoraReelgenerator.presentation.utils.Media3TransitionEngine.drawTransition].
 *
 * Guarantees that whatever transition the user selects (Fade, Dissolve, Wipe, Slide, Zoom, Flash, Blur, Glitch, etc.),
 * they can see it live during playback in the preview player.
 * If transition is "None" or duration <= 0, nothing is rendered (clean cut).
 */
@Composable
fun PreviewTransitionOverlay(
    transitionType: String,
    transitionDurationMs: Long,
    currentPlaybackTimeMs: Long,
    totalDurationMs: Long,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    previewTrigger: Long = 0L // Increment or change to trigger an instant preview cycle
) {
    val canonical = Media3TransitionEngine.normalizeTransitionId(transitionType)
    if (canonical == "None") {
        return
    }

    val effectiveTransMs = if (transitionDurationMs > 0L) {
        transitionDurationMs.coerceIn(200L, (totalDurationMs / 2).coerceAtLeast(300L))
    } else {
        700L
    }

    // Interactive animated preview for manual trigger (e.g. when user clicks a transition in the editor)
    val manualAnimProgress = remember { Animatable(0f) }

    LaunchedEffect(previewTrigger, canonical) {
        if (previewTrigger > 0L) {
            manualAnimProgress.snapTo(1f)
            manualAnimProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = effectiveTransMs.toInt().coerceIn(300, 1500),
                    easing = FastOutSlowInEasing
                )
            )
        }
    }

    // Determine playback progress:
    val playbackProgress = if (isPlaying && totalDurationMs > 0L) {
        val isEntering = currentPlaybackTimeMs < effectiveTransMs
        val isExiting = currentPlaybackTimeMs > (totalDurationMs - effectiveTransMs)
        when {
            isEntering -> {
                (1.0f - (currentPlaybackTimeMs.toFloat() / effectiveTransMs)).coerceIn(0f, 1f)
            }
            isExiting -> {
                ((currentPlaybackTimeMs - (totalDurationMs - effectiveTransMs)).toFloat() / effectiveTransMs).coerceIn(0f, 1f)
            }
            else -> 0f
        }
    } else {
        0f
    }

    val progress = if (manualAnimProgress.value > 0.001f) {
        manualAnimProgress.value
    } else {
        playbackProgress
    }

    if (progress <= 0.001f) {
        return
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        when (canonical) {
            "Fade" -> {
                val alpha = progress.coerceIn(0f, 1f)
                drawRect(
                    color = Color.Black.copy(alpha = alpha),
                    size = size
                )
            }

            "Fade White" -> {
                val alpha = progress.coerceIn(0f, 1f)
                drawRect(
                    color = Color.White.copy(alpha = alpha),
                    size = size
                )
            }

            "Dissolve" -> {
                val alpha = (progress * 0.90f).coerceIn(0f, 0.90f)
                drawRect(
                    color = Color(0xFF101016).copy(alpha = alpha),
                    size = size
                )
            }

            "Blur" -> {
                val alpha = (progress * 0.82f).coerceIn(0f, 0.82f)
                drawRect(
                    color = Color(0xFF161622).copy(alpha = alpha),
                    size = size
                )
            }

            "Wipe Left" -> {
                val wipeWidth = width * progress
                val left = width - wipeWidth
                drawRect(
                    color = Color(0xFF0C0C10),
                    topLeft = Offset(left, 0f),
                    size = Size(wipeWidth, height)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(left, 0f),
                    end = Offset(left, height),
                    strokeWidth = 6f
                )
            }

            "Wipe Right" -> {
                val wipeWidth = width * progress
                drawRect(
                    color = Color(0xFF0C0C10),
                    topLeft = Offset(0f, 0f),
                    size = Size(wipeWidth, height)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(wipeWidth, 0f),
                    end = Offset(wipeWidth, height),
                    strokeWidth = 6f
                )
            }

            "Wipe Up" -> {
                val wipeHeight = height * progress
                val top = height - wipeHeight
                drawRect(
                    color = Color(0xFF0C0C10),
                    topLeft = Offset(0f, top),
                    size = Size(width, wipeHeight)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(0f, top),
                    end = Offset(width, top),
                    strokeWidth = 6f
                )
            }

            "Wipe Down" -> {
                val wipeHeight = height * progress
                drawRect(
                    color = Color(0xFF0C0C10),
                    topLeft = Offset(0f, 0f),
                    size = Size(width, wipeHeight)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(0f, wipeHeight),
                    end = Offset(width, wipeHeight),
                    strokeWidth = 6f
                )
            }

            "Circle Wipe" -> {
                val maxR = hypot(width / 2f, height / 2f)
                val curR = maxR * (1f - progress)
                val circlePath = Path().apply {
                    addRect(androidx.compose.ui.geometry.Rect(0f, 0f, width, height))
                }
                drawPath(circlePath, Color(0xFF0C0C10).copy(alpha = progress.coerceIn(0f, 1f)))
                drawCircle(
                    color = Color(0xFFFF5722).copy(alpha = 0.8f),
                    radius = curR,
                    center = Offset(width / 2f, height / 2f),
                    style = Stroke(width = 5f)
                )
            }

            "Slide Left" -> {
                val w = width * progress
                val left = width - w
                drawRect(
                    color = Color(0xFF0A0A0E).copy(alpha = (progress * 0.88f).coerceIn(0f, 0.88f)),
                    topLeft = Offset(left, 0f),
                    size = Size(w, height)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(left, 0f),
                    end = Offset(left, height),
                    strokeWidth = 7f
                )
            }

            "Slide Right" -> {
                val w = width * progress
                drawRect(
                    color = Color(0xFF0A0A0E).copy(alpha = (progress * 0.88f).coerceIn(0f, 0.88f)),
                    topLeft = Offset(0f, 0f),
                    size = Size(w, height)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(w, 0f),
                    end = Offset(w, height),
                    strokeWidth = 7f
                )
            }

            "Slide Up" -> {
                val h = height * progress
                val top = height - h
                drawRect(
                    color = Color(0xFF0A0A0E).copy(alpha = (progress * 0.88f).coerceIn(0f, 0.88f)),
                    topLeft = Offset(0f, top),
                    size = Size(width, h)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(0f, top),
                    end = Offset(width, top),
                    strokeWidth = 7f
                )
            }

            "Slide Down" -> {
                val h = height * progress
                drawRect(
                    color = Color(0xFF0A0A0E).copy(alpha = (progress * 0.88f).coerceIn(0f, 0.88f)),
                    topLeft = Offset(0f, 0f),
                    size = Size(width, h)
                )
                drawLine(
                    color = Color(0xFFFF5722),
                    start = Offset(0f, h),
                    end = Offset(width, h),
                    strokeWidth = 7f
                )
            }

            "Zoom In", "Zoom Out" -> {
                val borderThickness = width * 0.18f * progress
                val alpha = (progress * 0.88f).coerceIn(0f, 0.88f)
                val vignetteColor = Color.Black.copy(alpha = alpha)

                drawRect(
                    color = vignetteColor,
                    topLeft = Offset(0f, 0f),
                    size = Size(width, borderThickness)
                )
                drawRect(
                    color = vignetteColor,
                    topLeft = Offset(0f, height - borderThickness),
                    size = Size(width, borderThickness)
                )
                drawRect(
                    color = vignetteColor,
                    topLeft = Offset(0f, borderThickness),
                    size = Size(borderThickness, (height - 2 * borderThickness).coerceAtLeast(0f))
                )
                drawRect(
                    color = vignetteColor,
                    topLeft = Offset(width - borderThickness, borderThickness),
                    size = Size(borderThickness, (height - 2 * borderThickness).coerceAtLeast(0f))
                )
            }

            "Shake Zoom" -> {
                val shakeOffset = (sin(progress * 28.0) * 16.0 * progress).toFloat()
                val border = width * 0.15f * progress
                drawRect(
                    color = Color.Black.copy(alpha = (progress * 0.85f).coerceIn(0f, 0.85f)),
                    topLeft = Offset(0f, 0f),
                    size = Size(width, border + shakeOffset)
                )
                drawRect(
                    color = Color.Black.copy(alpha = (progress * 0.85f).coerceIn(0f, 0.85f)),
                    topLeft = Offset(0f, height - border + shakeOffset),
                    size = Size(width, border)
                )
            }

            "Spin" -> {
                rotate(degrees = progress * 90f, pivot = Offset(width / 2f, height / 2f)) {
                    drawRect(
                        color = Color(0xFF0F0F14).copy(alpha = (progress * 0.75f).coerceIn(0f, 0.75f)),
                        size = size
                    )
                }
            }

            "Flash White" -> {
                val alpha = (progress * 0.95f).coerceIn(0f, 0.95f)
                drawRect(
                    color = Color.White.copy(alpha = alpha),
                    size = size
                )
            }

            "Glitch" -> {
                val sliceHeight = (height / 14f).coerceAtLeast(10f)
                val glitchAlpha = (progress * 0.85f).coerceIn(0f, 0.85f)
                for (i in 0..14) {
                    if (i % 3 == 0) {
                        val y = i * sliceHeight
                        val xOffset = ((i % 4) - 2) * 20f * progress
                        drawRect(
                            color = Color(0xFF00E5FF).copy(alpha = glitchAlpha),
                            topLeft = Offset(xOffset, y),
                            size = Size(width, sliceHeight * 0.4f)
                        )
                    } else if (i % 3 == 1) {
                        val y = i * sliceHeight
                        val xOffset = (((i + 1) % 4) - 2) * -18f * progress
                        drawRect(
                            color = Color(0xFFFF0055).copy(alpha = glitchAlpha),
                            topLeft = Offset(xOffset, y),
                            size = Size(width, sliceHeight * 0.4f)
                        )
                    }
                }
            }

            "Film Roll" -> {
                val rollOffset = (progress * height) % height
                drawRect(
                    color = Color(0xFF0A0A0C).copy(alpha = 0.90f),
                    topLeft = Offset(0f, rollOffset),
                    size = Size(width, height * 0.12f)
                )
            }

            else -> {
                val alpha = progress.coerceIn(0f, 1f)
                drawRect(
                    color = Color.Black.copy(alpha = alpha),
                    size = size
                )
            }
        }
    }
}
