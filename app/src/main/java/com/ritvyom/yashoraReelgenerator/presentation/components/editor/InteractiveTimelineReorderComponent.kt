package com.ritvyom.yashoraReelgenerator.presentation.components.editor

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize
import java.util.Locale

/**
 * Interactive Timeline Reorder Component:
 * Allows users to drag and drop scene sequence thumbnails to rearrange their
 * video timeline sequence before final rendering.
 *
 * Features:
 * - Direct drag-and-drop thumbnail reordering with visual lift, glow & insertion line
 * - 1-tap quick Move Earlier (◀) and Move Later (▶) buttons
 * - Sequence index badges (#1, #2, #3...) updating in real time
 * - Duration & Media Type badges
 * - Reverse Sequence (⇄) and Reset options
 * - Preview selection synchronization
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InteractiveTimelineReorderSheet(
    scenes: List<Scene>,
    selectedSceneIndex: Int,
    appLanguage: String,
    onSelectScene: (Int) -> Unit,
    onReorderScenes: (fromIndex: Int, toIndex: Int) -> Unit,
    onReverseSequence: () -> Unit,
    onOpenTransition: ((clipIndex: Int) -> Unit)? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val isSmallWidth = configuration.screenWidthDp <= 360

    // Keep an initial snapshot to allow resetting order if desired
    val initialSnapshot = remember { scenes.map { it.sceneNumber } }

    var draggedIndex by remember { mutableStateOf<Int?>(null) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var targetHoverIndex by remember { mutableStateOf<Int?>(null) }

    val totalDurationSec = remember(scenes) {
        scenes.sumOf { it.durationSeconds }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF14141A),
        contentColor = Color.White,
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = Color(0xFF3E3E50))
        },
        modifier = modifier.testTag("interactive_timeline_reorder_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            // Header with title, clip count, and action buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(YouCutOrange.copy(alpha = 0.18f))
                            .border(1.dp, YouCutOrange.copy(alpha = 0.6f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Reorder,
                            contentDescription = null,
                            tint = YouCutOrange,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Arrange Sequence".localize(appLanguage),
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${scenes.size} clips • ${totalDurationSec}s total".localize(appLanguage),
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 11.5.sp
                        )
                    }
                }

                // Header Action buttons (Reverse sequence & Done)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Reverse sequence button
                    OutlinedButton(
                        onClick = {
                            onReverseSequence()
                            Toast.makeText(context, "Sequence Inverted".localize(appLanguage), Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Color(0xFFFFB74D)
                        ),
                        border = BorderStroke(1.dp, Color(0xFFFFB74D).copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Reverse".localize(appLanguage),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Apply / Done button
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = YouCutOrange,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("apply_reorder_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Done".localize(appLanguage),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Quick instruction tip banner
            Surface(
                color = Color(0xFF1E1E28),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color(0xFF2C2C3E)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = YouCutOrange,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Hold and drag any clip to reorder, or use the ◀ ▶ buttons below each clip.".localize(appLanguage),
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 11.sp,
                        lineHeight = 14.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Sequence Cards List (Horizontal Draggable Ribbon)
            val listState = rememberLazyListState()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (isLandscape) 260.dp else 420.dp)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(
                    items = scenes,
                    key = { _, scene -> "reorder_scene_${scene.sceneNumber}" }
                ) { index, scene ->
                    val isSelected = index == selectedSceneIndex
                    val isBeingDragged = draggedIndex == index
                    val isTargetHover = targetHoverIndex == index && draggedIndex != index

                    val animatedScale by animateFloatAsState(
                        targetValue = if (isBeingDragged) 1.03f else 1.0f,
                        label = "drag_scale"
                    )

                    val elevation = if (isBeingDragged) 12.dp else 1.dp
                    val borderColor = when {
                        isBeingDragged -> YouCutOrange
                        isTargetHover -> Color(0xFFFFD54F)
                        isSelected -> YouCutOrange.copy(alpha = 0.7f)
                        else -> Color(0xFF2E2E3E)
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isBeingDragged) Color(0xFF262636) else Color(0xFF1C1C26),
                        border = BorderStroke(if (isBeingDragged || isSelected || isTargetHover) 2.dp else 1.dp, borderColor),
                        shadowElevation = elevation,
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isBeingDragged) 10f else 1f)
                            .scale(animatedScale)
                            .graphicsLayer {
                                if (isBeingDragged) {
                                    translationY = dragOffsetY
                                }
                            }
                            .clickable {
                                onSelectScene(index)
                            }
                            .testTag("reorder_item_$index")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 1. Drag Handle with Long-press drag gesture
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF28283A))
                                    .pointerInput(index, scenes.size) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                draggedIndex = index
                                                dragOffsetY = 0f
                                                targetHoverIndex = index
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount.y
                                                // Estimate step based on row height (~80dp)
                                                val steps = (dragOffsetY / 180f).toInt()
                                                val candidate = (index + steps).coerceIn(0, scenes.lastIndex)
                                                targetHoverIndex = candidate
                                            },
                                            onDragEnd = {
                                                val from = draggedIndex
                                                val to = targetHoverIndex
                                                if (from != null && to != null && from != to) {
                                                    onReorderScenes(from, to)
                                                    Toast.makeText(
                                                        context,
                                                        "Moved to #${to + 1}".localize(appLanguage),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                                draggedIndex = null
                                                targetHoverIndex = null
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                draggedIndex = null
                                                targetHoverIndex = null
                                                dragOffsetY = 0f
                                            }
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DragHandle,
                                    contentDescription = "Drag to reorder",
                                    tint = if (isBeingDragged) YouCutOrange else Color.White.copy(alpha = 0.7f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            // 2. Scene Sequence Number Badge
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) YouCutOrange else Color(0xFF333348)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "#${index + 1}",
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            // 3. High-Quality Media Thumbnail
                            Box(
                                modifier = Modifier
                                    .size(width = 80.dp, height = 56.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF262634))
                                    .border(1.dp, Color(0xFF3A3A4E), RoundedCornerShape(6.dp))
                            ) {
                                val path = scene.mediaPath
                                if (!path.isNullOrEmpty()) {
                                    val imgRequest = remember(path) {
                                        ImageRequest.Builder(context)
                                            .data(path)
                                            .crossfade(false)
                                            .memoryCachePolicy(CachePolicy.ENABLED)
                                            .diskCachePolicy(CachePolicy.ENABLED)
                                            .build()
                                    }
                                    AsyncImage(
                                        model = imgRequest,
                                        contentDescription = scene.subtitle,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(Color(0xFF2E2E40), Color(0xFF1E1E2A))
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

                                // Media Type & Duration badges on thumbnail
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(2.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color.Black.copy(alpha = 0.8f))
                                        .padding(horizontal = 3.dp, vertical = 1.dp)
                                ) {
                                    Text(
                                        text = "${scene.durationSeconds}s",
                                        color = Color.White,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }

                                if (scene.mediaType == "VIDEO") {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(2.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(YouCutOrange)
                                            .padding(horizontal = 2.dp, vertical = 1.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Videocam,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(9.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            // 4. Scene Details (Visual prompt or Narration snippet)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 4.dp)
                            ) {
                                val label = scene.subtitle.ifBlank {
                                    scene.narrationText.ifBlank {
                                        scene.visualPrompt.ifBlank { "Scene ${index + 1}" }
                                    }
                                }
                                Text(
                                    text = label,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(3.dp),
                                        color = Color(0xFF2E2E3E)
                                    ) {
                                        Text(
                                            text = scene.mediaType,
                                            color = Color.White.copy(alpha = 0.7f),
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                    if (scene.speedMultiplier != 1.0f) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Surface(
                                            shape = RoundedCornerShape(3.dp),
                                            color = YouCutOrange.copy(alpha = 0.2f)
                                        ) {
                                            Text(
                                                text = "${scene.speedMultiplier}x",
                                                color = YouCutOrange,
                                                fontSize = 8.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // 5. 1-Tap Quick Move Buttons (◀ Move Earlier, ▶ Move Later)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                // Move Earlier button
                                IconButton(
                                    onClick = {
                                        if (index > 0) {
                                            onReorderScenes(index, index - 1)
                                        }
                                    },
                                    enabled = index > 0,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (index > 0) Color(0xFF282838) else Color(0xFF1E1E28))
                                        .testTag("move_earlier_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowBack,
                                        contentDescription = "Move earlier",
                                        tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.2f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                // Move Later button
                                IconButton(
                                    onClick = {
                                        if (index < scenes.size - 1) {
                                            onReorderScenes(index, index + 1)
                                        }
                                    },
                                    enabled = index < scenes.size - 1,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (index < scenes.size - 1) Color(0xFF282838) else Color(0xFF1E1E28))
                                        .testTag("move_later_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowForward,
                                        contentDescription = "Move later",
                                        tint = if (index < scenes.size - 1) Color.White else Color.White.copy(alpha = 0.2f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Transition connector between adjacent reordered clips
                    if (index < scenes.size - 1) {
                        val nextSc = scenes.getOrNull(index + 1)
                        val transName = com.ritvyom.yashoraReelgenerator.presentation.utils.Media3TransitionEngine.normalizeTransitionId(nextSc?.transitionType)
                        val hasTrans = transName != "None"
                        val transItem = com.ritvyom.yashoraReelgenerator.presentation.utils.Media3TransitionEngine.TRANSITIONS.find { it.id == transName }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (hasTrans) YouCutOrange.copy(alpha = 0.22f) else Color(0xFF222230),
                                border = BorderStroke(1.dp, if (hasTrans) YouCutOrange else Color(0xFF38384C)),
                                modifier = Modifier
                                    .clickable { onOpenTransition?.invoke(index + 1) }
                                    .testTag("reorder_transition_button_$index")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (hasTrans && transItem != null) transItem.iconEmoji else "⇋",
                                        fontSize = 12.sp
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (hasTrans) "Transition: $transName (${String.format(java.util.Locale.US, "%.1fs", (nextSc?.transitionDurationMs ?: 700L) / 1000f)})" else "Add Transition between Clips".localize(appLanguage),
                                        color = if (hasTrans) YouCutOrange else Color.White.copy(alpha = 0.75f),
                                        fontSize = 11.sp,
                                        fontWeight = if (hasTrans) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
