package com.ritvyom.yashoraReelgenerator.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ritvyom.yashoraReelgenerator.engine.DeviceCapabilityDetector
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize

data class AspectRatioSpec(
    val ratio: String,
    val widthRatio: Float,
    val heightRatio: Float,
    val subtitle: String,
    val orientationLabel: String
)

object StandardAspectRatios {
    val allSix: List<AspectRatioSpec> = listOf(
        AspectRatioSpec("9:16", 9f, 16f, "Reels / Shorts", "Vertical"),
        AspectRatioSpec("16:9", 16f, 9f, "YouTube / HD", "Widescreen"),
        AspectRatioSpec("1:1", 1f, 1f, "Square Post", "Square"),
        AspectRatioSpec("4:5", 4f, 5f, "IG Feed", "Portrait"),
        AspectRatioSpec("3:4", 3f, 4f, "Classic 3:4", "Portrait"),
        AspectRatioSpec("21:9", 21f, 9f, "Cinema Wide", "Ultrawide")
    )

    fun findSpec(ratio: String): AspectRatioSpec {
        return allSix.firstOrNull { it.ratio == ratio } ?: allSix.first()
    }
}

/**
 * Studio-grade 3x2 Aspect Ratio selector with mathematically accurate viewfinder frame
 * previews, platform labels, and a live output pixel dimensions summary strip.
 */
@Composable
fun AspectRatioSelectorGrid(
    selectedRatio: String,
    onSelectRatio: (String) -> Unit,
    modifier: Modifier = Modifier,
    options: List<AspectRatioSpec> = StandardAspectRatios.allSix,
    selectedResolution: String? = null,
    appLanguage: String = "English",
    showDimensionsBar: Boolean = true
) {
    val rows = remember(options) { options.chunked(3) }
    val activeSpec = remember(selectedRatio, options) {
        options.firstOrNull { it.ratio == selectedRatio } ?: StandardAspectRatios.findSpec(selectedRatio)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowItems.forEach { spec ->
                    AspectRatioOptionCard(
                        spec = spec,
                        isSelected = spec.ratio == selectedRatio,
                        appLanguage = appLanguage,
                        onClick = { onSelectRatio(spec.ratio) },
                        modifier = Modifier.weight(1f)
                    )
                }
                // Balance trailing row if options count is not a multiple of 3
                repeat(3 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        if (showDimensionsBar) {
            val pixelDims = remember(selectedRatio, selectedResolution) {
                if (!selectedResolution.isNullOrBlank()) {
                    DeviceCapabilityDetector.computeExportDimensions(selectedResolution, selectedRatio)
                } else {
                    null
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AspectRatio,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${activeSpec.ratio}  •  ${activeSpec.subtitle.localize(appLanguage)} (${activeSpec.orientationLabel.localize(appLanguage)})",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (pixelDims != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "${pixelDims.first}×${pixelDims.second}",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AspectRatioOptionCard(
    spec: AspectRatioSpec,
    isSelected: Boolean,
    appLanguage: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    val borderColor by animateColorAsState(
        targetValue = if (isSelected) primaryColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.28f),
        animationSpec = tween(durationMillis = 180),
        label = "ratioBorderColor"
    )
    val bgTopColor by animateColorAsState(
        targetValue = if (isSelected) primaryColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
        animationSpec = tween(durationMillis = 180),
        label = "ratioBgTop"
    )
    val bgBottomColor by animateColorAsState(
        targetValue = if (isSelected) primaryColor.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f),
        animationSpec = tween(durationMillis = 180),
        label = "ratioBgBottom"
    )

    val shape = RoundedCornerShape(14.dp)

    Box(
        modifier = modifier
            .heightIn(min = 96.dp)
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(colors = listOf(bgTopColor, bgBottomColor))
            )
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = borderColor,
                shape = shape
            )
            .semantics {
                selected = isSelected
                contentDescription = "${spec.ratio} ${spec.subtitle}"
            }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .testTag("aspect_ratio_card_${spec.ratio.replace(":", "_")}")
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        if (isSelected) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = primaryColor,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(14.dp)
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Mathematically accurate miniature video canvas glyph
            AspectRatioFrameGlyph(
                ratio = spec.ratio,
                widthRatio = spec.widthRatio,
                heightRatio = spec.heightRatio,
                isSelected = isSelected,
                activeColor = primaryColor,
                inactiveColor = mutedColor,
                modifier = Modifier.size(width = 48.dp, height = 36.dp)
            )

            Spacer(modifier = Modifier.height(7.dp))

            Text(
                text = spec.ratio,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (isSelected) primaryColor else onSurfaceColor,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(1.dp))

            Text(
                text = spec.subtitle.localize(appLanguage),
                fontSize = 9.5.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) onSurfaceColor.copy(alpha = 0.85f) else mutedColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Draws a true-proportion miniature video frame with pro viewfinder styling
 * so every aspect ratio (9:16, 16:9, 1:1, 4:5, 3:4, 21:9) is unmistakably distinct.
 */
@Composable
fun AspectRatioFrameGlyph(
    ratio: String,
    widthRatio: Float,
    heightRatio: Float,
    isSelected: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val stageW = size.width
        val stageH = size.height
        val padX = 2.dp.toPx()
        val padY = 2.dp.toPx()
        val availW = (stageW - padX * 2f).coerceAtLeast(8f)
        val availH = (stageH - padY * 2f).coerceAtLeast(8f)

        // Exact aspect ratio dimensions calibrated for clear visual separation on a shared stage
        val (rectW, rectH) = when (ratio) {
            "9:16" -> {
                val h = availH
                Pair(h * (9f / 16f), h)
            }
            "3:4" -> {
                val h = availH * 0.94f
                Pair(h * (3f / 4f), h)
            }
            "4:5" -> {
                val h = availH * 0.94f
                Pair(h * (4f / 5f), h)
            }
            "1:1" -> {
                val s = minOf(availW, availH) * 0.78f
                Pair(s, s)
            }
            "16:9" -> {
                val w = availW * 0.82f
                Pair(w, w * (9f / 16f))
            }
            "21:9" -> {
                val w = availW
                Pair(w, w * (9f / 21f))
            }
            else -> {
                val r = (widthRatio / heightRatio).coerceIn(0.3f, 3.0f)
                if (availW / availH > r) {
                    val h = availH * 0.88f
                    Pair(h * r, h)
                } else {
                    val w = availW * 0.88f
                    Pair(w, w / r)
                }
            }
        }

        val left = (stageW - rectW) / 2f
        val top = (stageH - rectH) / 2f
        val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())

        val strokeColor = if (isSelected) activeColor else inactiveColor.copy(alpha = 0.8f)
        val fillColor = if (isSelected) activeColor.copy(alpha = 0.22f) else inactiveColor.copy(alpha = 0.12f)

        // Subtle interior canvas fill so the exact silhouette stands out cleanly
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(left, top),
            size = Size(rectW, rectH),
            cornerRadius = corner
        )

        // Faint pro rule-of-thirds / viewfinder cross guides inside the frame
        val guideColor = if (isSelected) activeColor.copy(alpha = 0.25f) else inactiveColor.copy(alpha = 0.16f)
        val guideStroke = 0.7.dp.toPx()
        // Vertical 1/3 & 2/3 lines
        drawLine(
            color = guideColor,
            start = Offset(left + rectW / 3f, top + 1.5.dp.toPx()),
            end = Offset(left + rectW / 3f, top + rectH - 1.5.dp.toPx()),
            strokeWidth = guideStroke
        )
        drawLine(
            color = guideColor,
            start = Offset(left + rectW * 2f / 3f, top + 1.5.dp.toPx()),
            end = Offset(left + rectW * 2f / 3f, top + rectH - 1.5.dp.toPx()),
            strokeWidth = guideStroke
        )
        // Horizontal 1/3 & 2/3 lines
        drawLine(
            color = guideColor,
            start = Offset(left + 1.5.dp.toPx(), top + rectH / 3f),
            end = Offset(left + rectW - 1.5.dp.toPx(), top + rectH / 3f),
            strokeWidth = guideStroke
        )
        drawLine(
            color = guideColor,
            start = Offset(left + 1.5.dp.toPx(), top + rectH * 2f / 3f),
            end = Offset(left + rectW - 1.5.dp.toPx(), top + rectH * 2f / 3f),
            strokeWidth = guideStroke
        )

        // Outer crisp frame border
        drawRoundRect(
            color = strokeColor,
            topLeft = Offset(left, top),
            size = Size(rectW, rectH),
            cornerRadius = corner,
            style = Stroke(width = if (isSelected) 1.8.dp.toPx() else 1.3.dp.toPx())
        )

        // Pro camera corner L-brackets & center focal dot when selected
        if (isSelected) {
            val tick = minOf(rectW, rectH) * 0.22f
            val bracketStroke = 2.dp.toPx()
            val inset = 0.5.dp.toPx()
            val x0 = left + inset
            val y0 = top + inset
            val x1 = left + rectW - inset
            val y1 = top + rectH - inset

            // Top-left
            drawLine(activeColor, Offset(x0, y0 + tick), Offset(x0, y0), bracketStroke, StrokeCap.Round)
            drawLine(activeColor, Offset(x0, y0), Offset(x0 + tick, y0), bracketStroke, StrokeCap.Round)
            // Top-right
            drawLine(activeColor, Offset(x1 - tick, y0), Offset(x1, y0), bracketStroke, StrokeCap.Round)
            drawLine(activeColor, Offset(x1, y0), Offset(x1, y0 + tick), bracketStroke, StrokeCap.Round)
            // Bottom-left
            drawLine(activeColor, Offset(x0, y1 - tick), Offset(x0, y1), bracketStroke, StrokeCap.Round)
            drawLine(activeColor, Offset(x0, y1), Offset(x0 + tick, y1), bracketStroke, StrokeCap.Round)
            // Bottom-right
            drawLine(activeColor, Offset(x1 - tick, y1), Offset(x1, y1), bracketStroke, StrokeCap.Round)
            drawLine(activeColor, Offset(x1, y1 - tick), Offset(x1, y1), bracketStroke, StrokeCap.Round)

            // Subtle center focal point
            drawCircle(
                color = activeColor,
                radius = 1.6.dp.toPx(),
                center = Offset(left + rectW / 2f, top + rectH / 2f)
            )
        }
    }
}
