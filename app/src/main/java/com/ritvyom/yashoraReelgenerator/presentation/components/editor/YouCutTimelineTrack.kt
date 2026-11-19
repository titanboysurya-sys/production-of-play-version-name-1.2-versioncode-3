package com.ritvyom.yashoraReelgenerator.presentation.components.editor

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import com.ritvyom.yashoraReelgenerator.engine.timeline.IntelligentSnapEngine
import com.ritvyom.yashoraReelgenerator.engine.timeline.TimelineSnapPoint
import com.ritvyom.yashoraReelgenerator.engine.timeline.SnapPointType
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import kotlin.math.sin
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize
import java.util.Locale

/**
 * YouCut-style multi-track Filmstrip Timeline Component:
 * - Big Round Orange (+) button to pick & import user's own videos/photos
 * - Unmute / Mute clip audio quick toggle
 * - Time readouts: current playhead time "0:00.0" and "Total 0:22.9"
 * - Chronological filmstrip track with thumbnails, duration badges, selected clip orange handles,
 *   and orange vertical playhead bar with top/bottom indicator tabs.
 */
@Composable
fun YouCutTimelineTrack(
    scenes: List<Scene>,
    selectedSceneIndex: Int,
    currentPlaybackTimeMs: Long,
    totalDurationSeconds: Int,
    isAudioMuted: Boolean,
    appLanguage: String,
    onSelectScene: (Int) -> Unit,
    onAddMediaClick: () -> Unit,
    onToggleMuteAudio: () -> Unit,
    onScrubTime: (Long) -> Unit,
    onSplitClip: (Int) -> Unit,
    onDeleteClip: (Int) -> Unit,
    onReorderScenes: ((fromIndex: Int, toIndex: Int) -> Unit)? = null,
    onOpenReorderSheet: (() -> Unit)? = null,
    audioTrackName: String? = null,
    audioTrackDurationMs: Long = 0L,
    audioTrackStartMs: Long = 0L,
    onAudioTrackClick: (() -> Unit)? = null,
    onAddAudioTrackClick: (() -> Unit)? = null,
    onOpenTransitionManager: ((clipIndex: Int) -> Unit)? = null,
    onReplaceClip: ((clipIndex: Int) -> Unit)? = null,
    onSpeedAdjustClick: ((clipIndex: Int) -> Unit)? = null,
    isVoiceEnabled: Boolean = true,
    voiceVolume: Float = 0.8f,
    customVoiceName: String? = null,
    voiceTrimStartMs: Long = 0L,
    isMusicEnabled: Boolean = true,
    musicVolume: Float = 0.3f,
    musicCategory: String = "Cinematic",
    customMusicName: String? = null,
    musicTrimStartMs: Long = 0L,
    onToggleVoiceMute: (() -> Unit)? = null,
    onToggleMusicMute: (() -> Unit)? = null,
    onVoiceVolumeChange: ((Float) -> Unit)? = null,
    onMusicVolumeChange: ((Float) -> Unit)? = null,
    onVoiceTrimChange: ((Long, Long) -> Unit)? = null,
    onMusicTrimChange: ((Long, Long) -> Unit)? = null,
    onDeleteVoiceoverTrack: (() -> Unit)? = null,
    onDeleteMusicTrack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    // Timeline pinch-to-zoom factor (scales clip width, waveform, and precision trimming)
    var timelineZoom by remember { mutableFloatStateOf(1.0f) }

    // Auto-scroll timeline to keep current scene and playhead in view during playback & scene navigation
    LaunchedEffect(selectedSceneIndex) {
        if (selectedSceneIndex in scenes.indices) {
            try {
                listState.animateScrollToItem(selectedSceneIndex)
            } catch (e: Exception) {}
        }
    }

    // Calculate candidate snap points from clip boundaries for magnetic timeline snapping
    val snapPoints = remember(scenes) {
        val points = mutableListOf<TimelineSnapPoint>()
        var accMs = 0L
        for ((idx, sc) in scenes.withIndex()) {
            val durMs = sc.durationSeconds * 1000L
            points.add(TimelineSnapPoint(accMs * 1000L, SnapPointType.CLIP_START, "Clip #" + (idx + 1) + " Start"))
            accMs += durMs
            points.add(TimelineSnapPoint(accMs * 1000L, SnapPointType.CLIP_END, "Clip #" + (idx + 1) + " End"))
        }
        points
    }
    var isSnappingActive by remember { mutableStateOf(false) }
    var activeSnapLabel by remember { mutableStateOf<String?>(null) }

    // Format time readouts like YouCut: "0:00.0" and "Total 0:22.9"
    val currentSec = currentPlaybackTimeMs / 1000f
    val currentFormatted = remember(currentPlaybackTimeMs) {
        val min = (currentSec / 60).toInt()
        val sec = currentSec % 60
        String.format(Locale.US, "%d:%04.1f", min, sec)
    }

    val totalFormatted = remember(totalDurationSeconds) {
        val min = totalDurationSeconds / 60
        val sec = (totalDurationSeconds % 60).toFloat()
        String.format(Locale.US, "Total %d:%04.1f", min, sec)
    }

    val configuration = LocalConfiguration.current
    val isSmallWidth = configuration.screenWidthDp <= 340
    val isCompactHeight = configuration.screenHeightDp < 600
    val isWideScreen = configuration.screenWidthDp >= 600

    val timelineBoxHeight = when {
        isCompactHeight -> 72.dp
        isSmallWidth -> 76.dp
        isWideScreen -> 96.dp
        else -> 84.dp
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF101014))
            .padding(vertical = 4.dp)
            .testTag("youcut_timeline_track")
    ) {
        // Main Timeline Row: Left Actions (Big Plus & Audio Mute) + Right Filmstrip Track
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isSmallWidth) 4.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1. Big Orange Circle (+) Button (YouCut Signature)
            val leftColumnWidth = if (isSmallWidth) 46.dp else 58.dp
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .width(leftColumnWidth)
                    .padding(end = if (isSmallWidth) 4.dp else 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isSmallWidth) 40.dp else 46.dp)
                        .clip(CircleShape)
                        .background(YouCutOrange)
                        .clickable(onClick = onAddMediaClick)
                        .testTag("timeline_add_media_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add Media to Timeline".localize(appLanguage),
                        tint = Color.White,
                        modifier = Modifier.size(if (isSmallWidth) 24.dp else 28.dp)
                    )
                }

                Spacer(modifier = Modifier.height(3.dp))

                // 2. Mute / Unmute Clip Audio Toggle Button
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onToggleMuteAudio)
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                        .testTag("timeline_mute_audio_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isAudioMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                        contentDescription = "Toggle Mute".localize(appLanguage),
                        tint = YouCutOrange,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Text(
                        text = if (isSmallWidth) (if (isAudioMuted) "Unmute" else "Mute")
                               else (if (isAudioMuted) "Unmute clip\naudio".localize(appLanguage) else "Mute clip\naudio".localize(appLanguage)),
                        color = YouCutOrange,
                        fontSize = if (isSmallWidth) 7.5.sp else 8.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 9.sp
                    )
                }
            }

            // 3. Filmstrip Timeline Area with orange playhead & pinch-to-zoom support
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(timelineBoxHeight)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1A1A22))
                    .border(1.dp, Color(0xFF2A2A38), RoundedCornerShape(8.dp))
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoom, _ ->
                            timelineZoom = (timelineZoom * zoom).coerceIn(0.5f, 2.5f)
                        }
                    }
                    .testTag("timeline_filmstrip_box")
            ) {
                var draggedClipIndex by remember { mutableStateOf<Int?>(null) }
                var draggedClipOffsetX by remember { mutableFloatStateOf(0f) }
                var targetReorderIndex by remember { mutableStateOf<Int?>(null) }

                LazyRow(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    itemsIndexed(
                        items = scenes,
                        key = { _, scene -> "timeline_scene_${scene.sceneNumber}" }
                    ) { index, scene ->
                        val isSelected = index == selectedSceneIndex
                        val isBeingDragged = draggedClipIndex == index
                        val isDropTarget = targetReorderIndex == index && draggedClipIndex != index
                        val clipWidth = (80.dp * (scene.durationSeconds / 4f) * timelineZoom).coerceIn(45.dp, 360.dp)

                        Box(
                            modifier = Modifier
                                .width(clipWidth)
                                .fillMaxHeight()
                                .zIndex(if (isBeingDragged) 10f else 1f)
                                .graphicsLayer {
                                    if (isBeingDragged) {
                                        translationX = draggedClipOffsetX
                                        scaleX = 1.06f
                                        scaleY = 1.06f
                                        shadowElevation = 16f
                                    }
                                }
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isBeingDragged) Color(0xFF282838) else Color(0xFF242430))
                                .border(
                                    width = if (isBeingDragged) 2.5.dp else if (isDropTarget) 2.dp else if (isSelected) 2.dp else 1.dp,
                                    color = if (isBeingDragged) YouCutOrange else if (isDropTarget) Color(0xFFFFD54F) else if (isSelected) YouCutOrange else Color(0xFF383848),
                                    shape = RoundedCornerShape(6.dp)
                                )
                                .pointerInput(index, scenes.size) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggedClipIndex = index
                                            draggedClipOffsetX = 0f
                                            targetReorderIndex = index
                                            onSelectScene(index)
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            draggedClipOffsetX += dragAmount.x
                                            val stepPx = 140f * timelineZoom
                                            val steps = (draggedClipOffsetX / stepPx).toInt()
                                            targetReorderIndex = (index + steps).coerceIn(0, scenes.lastIndex)
                                        },
                                        onDragEnd = {
                                            val from = draggedClipIndex
                                            val to = targetReorderIndex
                                            if (from != null && to != null && from != to) {
                                                onReorderScenes?.invoke(from, to)
                                            }
                                            draggedClipIndex = null
                                            targetReorderIndex = null
                                            draggedClipOffsetX = 0f
                                        },
                                        onDragCancel = {
                                            draggedClipIndex = null
                                            targetReorderIndex = null
                                            draggedClipOffsetX = 0f
                                        }
                                    )
                                }
                                .clickable { onSelectScene(index) }
                                .testTag("timeline_scene_$index")
                        ) {
                            if (isDropTarget) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color(0xFFFFD54F).copy(alpha = 0.25f))
                                        .border(2.dp, Color(0xFFFFD54F), RoundedCornerShape(6.dp))
                                )
                            }
                            if (isBeingDragged) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = YouCutOrange,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .padding(2.dp)
                                ) {
                                    Text(
                                        text = "⇄ #${(targetReorderIndex ?: index) + 1}",
                                        color = Color.White,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            // Thumbnail Preview
                            val path = scene.mediaPath
                            if (!path.isNullOrEmpty()) {
                                key(scene.sceneNumber, path) {
                                    val context = androidx.compose.ui.platform.LocalContext.current
                                    val thumbRequest = remember(path) {
                                        coil.request.ImageRequest.Builder(context)
                                            .data(path)
                                            .crossfade(false)
                                            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                                            .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                                            .build()
                                    }
                                    AsyncImage(
                                        model = thumbRequest,
                                        contentDescription = scene.subtitle,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(Color(0xFF2A2A3E), Color(0xFF1E1E2C))
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (scene.mediaType == "VIDEO") Icons.Default.Movie else Icons.Default.Image,
                                        contentDescription = null,
                                        tint = Color.White.copy(alpha = 0.5f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            // Subtle gradient overlay for text readability
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Black.copy(alpha = 0.35f),
                                                Color.Transparent,
                                                Color.Black.copy(alpha = 0.65f)
                                            )
                                        )
                                    )
                            )

                            // Top Info: Clip # and Type
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "#${index + 1}",
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                if (scene.mediaType == "VIDEO") {
                                    Icon(
                                        imageVector = Icons.Default.Videocam,
                                        contentDescription = null,
                                        tint = YouCutOrange,
                                        modifier = Modifier.size(10.dp)
                                    )
                                }
                            }

                            // Bottom Left Info: Speed Badge (0.5x, 1.0x, 1.5x, 2.0x)
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(3.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (scene.speedMultiplier != 1.0f) YouCutOrange else Color.Black.copy(alpha = 0.75f))
                                    .clickable {
                                        onSelectScene(index)
                                        onSpeedAdjustClick?.invoke(index)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "${scene.speedMultiplier}x",
                                    color = Color.White,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            // Bottom Info: Duration Badge (e.g. "5.0s")
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(3.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color.Black.copy(alpha = 0.75f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "${scene.durationSeconds}.0s",
                                    color = Color.White,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            // Selected Clip Trim Handles (Signature YouCut orange left/right border tabs)
                            if (isSelected) {
                                // Left Trim Handle
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterStart)
                                        .width(4.dp)
                                        .fillMaxHeight()
                                        .background(YouCutOrange)
                                )
                                // Right Trim Handle
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .width(4.dp)
                                        .fillMaxHeight()
                                        .background(YouCutOrange)
                                )

                                if (onReplaceClip != null) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = YouCutOrange.copy(alpha = 0.92f),
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .clickable { onReplaceClip(index) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Text("Replace", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        // Transition button between clips with accessible >=36dp touch target
                        if (index < scenes.size - 1) {
                            val nextScene = scenes.getOrNull(index + 1)
                            val nextTransRaw = nextScene?.transitionType
                            val nextTrans = com.ritvyom.yashoraReelgenerator.presentation.utils.Media3TransitionEngine.normalizeTransitionId(nextTransRaw)
                            val hasTransition = nextTrans != "None"
                            val transItem = com.ritvyom.yashoraReelgenerator.presentation.utils.Media3TransitionEngine.TRANSITIONS.find { it.id == nextTrans }

                            Box(
                                modifier = Modifier
                                    .sizeIn(minWidth = 36.dp, minHeight = 44.dp)
                                    .clickable { onOpenTransitionManager?.invoke(index + 1) }
                                    .testTag("timeline_transition_button_$index"),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(if (hasTransition) 26.dp else 22.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (hasTransition) YouCutOrange else Color(0xFF262634))
                                        .border(
                                            1.dp,
                                            if (hasTransition) Color.White else YouCutOrange.copy(alpha = 0.7f),
                                            RoundedCornerShape(6.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (hasTransition && transItem != null) {
                                        Text(text = transItem.iconEmoji, fontSize = 12.sp)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Animation,
                                            contentDescription = "Transition",
                                            tint = if (hasTransition) Color.White else YouCutOrange,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Orange Playhead Bar running vertically through the timeline with drag & magnetic snapping
                val playheadColor = if (isSnappingActive) Color(0xFFFFD54F) else YouCutOrange
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .width(if (isSnappingActive) 3.dp else 2.dp)
                        .fillMaxHeight()
                        .background(playheadColor)
                        .pointerInput(totalDurationSeconds, snapPoints) {
                            detectDragGestures(
                                onDragStart = { isSnappingActive = false },
                                onDragEnd = { isSnappingActive = false; activeSnapLabel = null },
                                onDragCancel = { isSnappingActive = false; activeSnapLabel = null },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val totalMs = (totalDurationSeconds * 1000L).coerceAtLeast(1000L)
                                    val deltaMs = (dragAmount.x * 20L).toLong()
                                    val candidateMs = (currentPlaybackTimeMs + deltaMs).coerceIn(0L, totalMs)
                                    val snapResult = IntelligentSnapEngine.findSnap(
                                        requestedTimeUs = candidateMs * 1000L,
                                        snapPoints = snapPoints,
                                        toleranceUs = 120_000L,
                                        enabled = true
                                    )
                                    if (snapResult.didSnap) {
                                        isSnappingActive = true
                                        activeSnapLabel = snapResult.snapPoint?.label
                                        onScrubTime(snapResult.snappedTimeUs / 1000L)
                                    } else {
                                        isSnappingActive = false
                                        activeSnapLabel = null
                                        onScrubTime(candidateMs)
                                    }
                                }
                            )
                        }
                ) {
                    // Top Handle Marker
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .size(if (isSnappingActive) 8.dp else 6.dp, if (isSnappingActive) 10.dp else 8.dp)
                            .background(playheadColor, RoundedCornerShape(2.dp))
                    )
                    // Bottom Handle Marker
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .size(if (isSnappingActive) 8.dp else 6.dp, if (isSnappingActive) 10.dp else 8.dp)
                            .background(playheadColor, RoundedCornerShape(2.dp))
                    )
                }

                // Snap indicator toast badge above playhead
                if (isSnappingActive && !activeSnapLabel.isNullOrEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xFF2E2000),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD54F)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("🧲", fontSize = 9.sp)
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = activeSnapLabel ?: "Snapped",
                                color = Color(0xFFFFD54F),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // State to track whether Voice (1) or Music (2) quick control drawer is expanded
        var expandedAudioTrack by remember { mutableIntStateOf(0) }
        val totalMs = (totalDurationSeconds * 1000L).coerceAtLeast(1000L)
        val playheadFrac = (currentPlaybackTimeMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)

        // =========================================================================
        // 4. MULTI-TRACK STACKED TIMELINE: TRACK 2 (🎙️ VOICE-OVER TRACK)
        // =========================================================================
        Spacer(modifier = Modifier.height(4.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isSmallWidth) 4.dp else 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF071E18))
                .border(1.dp, if (expandedAudioTrack == 1) Color(0xFF10B981) else Color(0xFF10B981).copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(vertical = 4.dp, horizontal = 6.dp)
                .testTag("track_voiceover_lane")
        ) {
            // Track 2 Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { expandedAudioTrack = if (expandedAudioTrack == 1) 0 else 1 }
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        tint = if (isVoiceEnabled) Color(0xFF10B981) else Color.Gray,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "VOICE-OVER".localize(appLanguage),
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = if (isVoiceEnabled) Color(0xFF10B981).copy(alpha = 0.2f) else Color(0xFFEF4444).copy(alpha = 0.2f),
                        shape = RoundedCornerShape(3.dp)
                    ) {
                        Text(
                            text = if (isVoiceEnabled) "${(voiceVolume * 100).toInt()}%" else "MUTED",
                            color = if (isVoiceEnabled) Color(0xFF10B981) else Color(0xFFEF4444),
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Quick Mute Button
                    if (onToggleVoiceMute != null) {
                        IconButton(
                            onClick = onToggleVoiceMute,
                            modifier = Modifier.size(22.dp)
                        ) {
                            Icon(
                                imageVector = if (isVoiceEnabled && voiceVolume > 0f) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                                contentDescription = "Mute Voice",
                                tint = if (isVoiceEnabled) Color(0xFF10B981) else Color.Gray,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    // Tune/Expand Button
                    IconButton(
                        onClick = { expandedAudioTrack = if (expandedAudioTrack == 1) 0 else 1 },
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = if (expandedAudioTrack == 1) Icons.Default.KeyboardArrowUp else Icons.Default.Tune,
                            contentDescription = "Adjust Voice",
                            tint = Color.LightGray,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Scene-by-Scene Voiceover Waveform Blocks (Aligned horizontally)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF03110D))
                    .clickable { expandedAudioTrack = if (expandedAudioTrack == 1) 0 else 1 }
            ) {
                // Waveform rendering
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val totalSec = totalDurationSeconds.coerceAtLeast(1).toFloat()

                    var curX = 0f
                    for ((idx, sc) in scenes.withIndex()) {
                        val sceneWidth = (sc.durationSeconds.toFloat() / totalSec) * w
                        val barsInScene = (sceneWidth / 5.dp.toPx()).toInt().coerceAtLeast(2)
                        val barW = 2.5.dp.toPx()

                        for (b in 0 until barsInScene) {
                            val bx = curX + (b * (sceneWidth / barsInScene))
                            val normB = b.toFloat() / barsInScene.toFloat()
                            val amp = if (isVoiceEnabled) {
                                (0.3f + 0.65f * kotlin.math.abs(sin(normB * 10.0 + idx))).toFloat()
                            } else 0.15f
                            val barH = (h * 0.75f * amp).coerceAtLeast(2.dp.toPx())

                            drawRoundRect(
                                color = if (isVoiceEnabled) Color(0xFF10B981).copy(alpha = 0.85f) else Color.Gray.copy(alpha = 0.3f),
                                topLeft = Offset(bx, (h - barH) / 2f),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                            )
                        }

                        // Divider line between scenes
                        if (idx < scenes.size - 1) {
                            drawLine(
                                color = Color.White.copy(alpha = 0.2f),
                                start = Offset(curX + sceneWidth, 0f),
                                end = Offset(curX + sceneWidth, h),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                        curX += sceneWidth
                    }

                    // Playhead Line
                    val playheadX = w * playheadFrac
                    drawLine(
                        color = Color(0xFFFF4081),
                        start = Offset(playheadX, 0f),
                        end = Offset(playheadX, h),
                        strokeWidth = 2.dp.toPx()
                    )
                }

                // Scene text hints
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for ((idx, sc) in scenes.withIndex()) {
                        val sceneFrac = sc.durationSeconds.toFloat() / totalDurationSeconds.coerceAtLeast(1).toFloat()
                        Box(
                            modifier = Modifier.weight(sceneFrac.coerceAtLeast(0.01f)),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = "#${idx + 1} " + (sc.narrationText.takeIf { it.isNotBlank() } ?: "Voice").take(10),
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 8.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Expanded Inline Controls for Voiceover (Volume Slider & Trim Steppers)
            AnimatedVisibility(visible = expandedAudioTrack == 1) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Voice Vol".localize(appLanguage) + ": ${(voiceVolume * 100).toInt()}%",
                            color = Color.White,
                            fontSize = 10.sp,
                            modifier = Modifier.width(84.dp)
                        )
                        Slider(
                            value = voiceVolume,
                            onValueChange = { onVoiceVolumeChange?.invoke(it) },
                            valueRange = 0f..2f,
                            modifier = Modifier.weight(1f).height(24.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF10B981),
                                activeTrackColor = Color(0xFF10B981)
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Trim Start: ${String.format(Locale.US, "%.1fs", voiceTrimStartMs / 1000f)}",
                            color = Color.LightGray,
                            fontSize = 9.5.sp
                        )
                        Row {
                            OutlinedButton(
                                onClick = {
                                    val newStart = (voiceTrimStartMs - 500L).coerceAtLeast(0L)
                                    onVoiceTrimChange?.invoke(newStart, 0L)
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("-0.5s", fontSize = 9.sp, color = Color(0xFF10B981))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            OutlinedButton(
                                onClick = {
                                    val newStart = (voiceTrimStartMs + 500L).coerceAtMost(totalMs - 1000L)
                                    onVoiceTrimChange?.invoke(newStart, 0L)
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("+0.5s", fontSize = 9.sp, color = Color(0xFF10B981))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            OutlinedButton(
                                onClick = { onVoiceTrimChange?.invoke(0L, 0L) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("Reset", fontSize = 9.sp, color = Color.Gray)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Voice Actions:".localize(appLanguage), color = Color.Gray, fontSize = 9.sp)
                        if (onDeleteVoiceoverTrack != null) {
                            OutlinedButton(
                                onClick = onDeleteVoiceoverTrack,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                                border = BorderStroke(1.dp, Color(0xFFEF4444)),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(11.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Delete Voiceover File".localize(appLanguage), fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // =========================================================================
        // 5. MULTI-TRACK STACKED TIMELINE: TRACK 3 (🎵 BACKGROUND MUSIC TRACK)
        // =========================================================================
        Spacer(modifier = Modifier.height(4.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isSmallWidth) 4.dp else 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF1A0E2E))
                .border(1.dp, if (expandedAudioTrack == 2) Color(0xFF8B5CF6) else Color(0xFF8B5CF6).copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(vertical = 4.dp, horizontal = 6.dp)
                .testTag("track_bg_music_lane")
        ) {
            // Track 3 Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { expandedAudioTrack = if (expandedAudioTrack == 2) 0 else 2 }
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = if (isMusicEnabled) Color(0xFF8B5CF6) else Color.Gray,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "BG MUSIC".localize(appLanguage),
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = if (isMusicEnabled) Color(0xFF8B5CF6).copy(alpha = 0.2f) else Color(0xFFEF4444).copy(alpha = 0.2f),
                        shape = RoundedCornerShape(3.dp)
                    ) {
                        Text(
                            text = (customMusicName ?: musicCategory).take(14) + " (${(musicVolume * 100).toInt()}%)",
                            color = if (isMusicEnabled) Color(0xFF8B5CF6) else Color(0xFFEF4444),
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Quick Mute Button
                    if (onToggleMusicMute != null) {
                        IconButton(
                            onClick = onToggleMusicMute,
                            modifier = Modifier.size(22.dp)
                        ) {
                            Icon(
                                imageVector = if (isMusicEnabled && musicVolume > 0f) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                                contentDescription = "Mute Music",
                                tint = if (isMusicEnabled) Color(0xFF8B5CF6) else Color.Gray,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    // Tune/Expand Button
                    IconButton(
                        onClick = { expandedAudioTrack = if (expandedAudioTrack == 2) 0 else 2 },
                        modifier = Modifier.size(22.dp)
                    ) {
                        Icon(
                            imageVector = if (expandedAudioTrack == 2) Icons.Default.KeyboardArrowUp else Icons.Default.Tune,
                            contentDescription = "Adjust Music",
                            tint = Color.LightGray,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Continuous Music Waveform Track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF0F061C))
                    .clickable { expandedAudioTrack = if (expandedAudioTrack == 2) 0 else 2 }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val barsCount = 64
                    val barW = 2.5.dp.toPx()
                    val gap = (w - (barsCount * barW)) / barsCount.coerceAtLeast(1)

                    val startX = w * (musicTrimStartMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 0.95f)

                    for (i in 0 until barsCount) {
                        val x = i * (barW + gap)
                        val inRange = x >= startX
                        val norm = i.toFloat() / barsCount.toFloat()
                        val amp = if (isMusicEnabled) {
                            (0.35f + 0.6f * kotlin.math.abs(sin(norm * 14.0) * sin(norm * 8.0 + 1.5))).toFloat()
                        } else 0.15f
                        val barH = (h * 0.75f * amp).coerceAtLeast(2.dp.toPx())

                        drawRoundRect(
                            color = if (isMusicEnabled && inRange) Color(0xFF8B5CF6).copy(alpha = 0.85f) else Color.Gray.copy(alpha = 0.3f),
                            topLeft = Offset(x, (h - barH) / 2f),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                        )
                    }

                    // Music start trim handle
                    if (isMusicEnabled && startX > 0f) {
                        drawLine(
                            color = Color.White,
                            start = Offset(startX, 0f),
                            end = Offset(startX, h),
                            strokeWidth = 2.dp.toPx()
                        )
                    }

                    // Playhead line
                    val playheadX = w * playheadFrac
                    drawLine(
                        color = Color(0xFFFF4081),
                        start = Offset(playheadX, 0f),
                        end = Offset(playheadX, h),
                        strokeWidth = 2.dp.toPx()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Start: ${String.format(Locale.US, "%.1fs", musicTrimStartMs / 1000f)}",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 8.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = (customMusicName ?: musicCategory) + " (Looping)".localize(appLanguage),
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 8.sp
                    )
                }
            }

            // Expanded Inline Controls for Music (Volume Slider & Offset Steppers)
            AnimatedVisibility(visible = expandedAudioTrack == 2) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Music Vol".localize(appLanguage) + ": ${(musicVolume * 100).toInt()}%",
                            color = Color.White,
                            fontSize = 10.sp,
                            modifier = Modifier.width(84.dp)
                        )
                        Slider(
                            value = musicVolume,
                            onValueChange = { onMusicVolumeChange?.invoke(it) },
                            valueRange = 0f..2f,
                            modifier = Modifier.weight(1f).height(24.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF8B5CF6),
                                activeTrackColor = Color(0xFF8B5CF6)
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Start Offset: ${String.format(Locale.US, "%.1fs", musicTrimStartMs / 1000f)}",
                            color = Color.LightGray,
                            fontSize = 9.5.sp
                        )
                        Row {
                            OutlinedButton(
                                onClick = {
                                    val newStart = (musicTrimStartMs - 1000L).coerceAtLeast(0L)
                                    onMusicTrimChange?.invoke(newStart, 0L)
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("-1.0s", fontSize = 9.sp, color = Color(0xFF8B5CF6))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            OutlinedButton(
                                onClick = {
                                    val newStart = (musicTrimStartMs + 1000L).coerceAtMost(totalMs - 1000L)
                                    onMusicTrimChange?.invoke(newStart, 0L)
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("+1.0s", fontSize = 9.sp, color = Color(0xFF8B5CF6))
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            OutlinedButton(
                                onClick = { onMusicTrimChange?.invoke(0L, 0L) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp)
                            ) {
                                Text("Reset", fontSize = 9.sp, color = Color.Gray)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Music Actions:".localize(appLanguage), color = Color.Gray, fontSize = 9.sp)
                        if (onDeleteMusicTrack != null) {
                            OutlinedButton(
                                onClick = onDeleteMusicTrack,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                                border = BorderStroke(1.dp, Color(0xFFEF4444)),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.height(24.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(11.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Delete Music Track".localize(appLanguage), fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    if (onAddAudioTrackClick != null) {
                        Button(
                            onClick = onAddAudioTrackClick,
                            modifier = Modifier.fillMaxWidth().height(28.dp),
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B5CF6).copy(alpha = 0.25f)),
                            border = BorderStroke(1.dp, Color(0xFF8B5CF6)),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, tint = Color(0xFF8B5CF6), modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Open Full Audio Studio / Import File".localize(appLanguage), fontSize = 10.sp, color = Color.White)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(3.dp))

        // Time Readout Row matching YouCut: Left = "0:00.0", Center = Zoom pill, Right = "Total 0:22.9"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = currentFormatted,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Interactive Sequence Arranger Button
                Surface(
                    color = Color(0xFF222230),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, YouCutOrange.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .clickable { onOpenReorderSheet?.invoke() }
                        .testTag("timeline_arrange_sequence_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Reorder,
                            contentDescription = "Arrange Sequence",
                            tint = YouCutOrange,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Arrange".localize(appLanguage),
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Zoom Controller Pill (Pinch or +/- Tap buttons)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                ) {
                IconButton(
                    onClick = { timelineZoom = (timelineZoom - 0.25f).coerceIn(0.6f, 3.5f) },
                    modifier = Modifier.size(20.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "Zoom Out",
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(12.dp)
                    )
                }
                Text(
                    text = "${(timelineZoom * 100).toInt()}%",
                    color = Color(0xFF00E676),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { timelineZoom = 1.0f }
                        .padding(horizontal = 4.dp)
                )
                IconButton(
                    onClick = { timelineZoom = (timelineZoom + 0.25f).coerceIn(0.6f, 3.5f) },
                    modifier = Modifier.size(20.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Zoom In",
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }

            Text(
                text = totalFormatted,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}
