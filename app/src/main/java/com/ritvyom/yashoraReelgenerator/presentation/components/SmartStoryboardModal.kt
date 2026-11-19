package com.ritvyom.yashoraReelgenerator.presentation.components

import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ritvyom.yashoraReelgenerator.domain.models.SmartStoryboard
import com.ritvyom.yashoraReelgenerator.domain.models.SmartStoryboardScene
import com.ritvyom.yashoraReelgenerator.domain.models.SmartStoryboardUiState
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize
import com.ritvyom.yashoraReelgenerator.presentation.viewmodels.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartStoryboardModal(
    viewModel: MainViewModel,
    appLanguageState: String,
    onDismiss: () -> Unit,
    onApplyToProject: (SmartStoryboard) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val storyboardState by viewModel.smartStoryboardState.collectAsState()
    val currentStoryboard by viewModel.currentStoryboard.collectAsState()

    var narrativePrompt by remember { mutableStateOf("") }
    var selectedDurationSec by remember { mutableIntStateOf(30) }
    var selectedStyle by remember { mutableStateOf("Cinematic 4K") }
    var selectedPacing by remember { mutableStateOf("Dynamic") }
    var editingSceneIndex by remember { mutableStateOf<Int?>(null) }

    // Pre-fill prompt if user already typed a script
    LaunchedEffect(Unit) {
        if (narrativePrompt.isEmpty() && viewModel.scriptText.value.isNotBlank()) {
            narrativePrompt = viewModel.scriptText.value
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        modifier = Modifier.fillMaxHeight(0.94f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        Color(0xFF6366F1),
                                        Color(0xFFEC4899)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Column {
                        Text(
                            text = "Smart Storyboard".localize(appLanguageState),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Gemini AI Scene Division & Visuals".localize(appLanguageState),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close".localize(appLanguageState),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(bottom = 12.dp)
            )

            // Content Body based on UI state
            when (val state = storyboardState) {
                is SmartStoryboardUiState.Idle, is SmartStoryboardUiState.Error -> {
                    StoryboardPromptInputView(
                        narrativePrompt = narrativePrompt,
                        onPromptChange = { narrativePrompt = it },
                        selectedDurationSec = selectedDurationSec,
                        onDurationSelect = { selectedDurationSec = it },
                        selectedStyle = selectedStyle,
                        onStyleSelect = { selectedStyle = it },
                        selectedPacing = selectedPacing,
                        onPacingSelect = { selectedPacing = it },
                        errorMessage = (state as? SmartStoryboardUiState.Error)?.errorMessage,
                        appLanguageState = appLanguageState,
                        onGenerate = {
                            if (narrativePrompt.trim().isEmpty()) {
                                Toast.makeText(
                                    context,
                                    "Please enter a narrative concept or story idea".localize(appLanguageState),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                viewModel.generateSmartStoryboard(
                                    prompt = narrativePrompt.trim(),
                                    targetDurationSec = selectedDurationSec,
                                    style = selectedStyle,
                                    language = viewModel.selectedLanguage.value,
                                    pacing = selectedPacing
                                )
                            }
                        }
                    )
                }

                is SmartStoryboardUiState.Generating -> {
                    StoryboardGeneratingView(
                        stepMessage = state.stepMessage,
                        progress = state.progress,
                        appLanguageState = appLanguageState
                    )
                }

                is SmartStoryboardUiState.Success -> {
                    StoryboardResultView(
                        storyboard = state.storyboard,
                        appLanguageState = appLanguageState,
                        editingSceneIndex = editingSceneIndex,
                        onToggleEdit = { idx ->
                            editingSceneIndex = if (editingSceneIndex == idx) null else idx
                        },
                        onUpdateScene = { sceneNum, narr, vis, dur ->
                            viewModel.updateStoryboardScene(sceneNum, narr, vis, dur)
                        },
                        onApply = {
                            onApplyToProject(state.storyboard)
                            onDismiss()
                        },
                        onRegenerate = {
                            viewModel.resetStoryboardState()
                        },
                        onCopyScript = {
                            val script = state.storyboard.toFullScript()
                            clipboardManager.setText(AnnotatedString(script))
                            Toast.makeText(
                                context,
                                "Script copied to clipboard!".localize(appLanguageState),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryboardPromptInputView(
    narrativePrompt: String,
    onPromptChange: (String) -> Unit,
    selectedDurationSec: Int,
    onDurationSelect: (Int) -> Unit,
    selectedStyle: String,
    onStyleSelect: (String) -> Unit,
    selectedPacing: String,
    onPacingSelect: (String) -> Unit,
    errorMessage: String?,
    appLanguageState: String,
    onGenerate: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Banner card explaining the feature
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.MovieFilter,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = "Gemini will automatically analyze your narrative, divide it into rhythmic timed scenes, and construct detailed visual shot prompts for stock footage & video generation.".localize(appLanguageState),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 18.sp
                )
            }
        }

        // Narrative prompt text field
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Describe Your Story or Narrative Idea".localize(appLanguageState),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            OutlinedTextField(
                value = narrativePrompt,
                onValueChange = onPromptChange,
                placeholder = {
                    Text(
                        "e.g., A lonely astronaut uncovers an ancient alien seed on a desolate red planet that begins to bloom into a glowing cosmic oasis...".localize(appLanguageState),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 110.dp, max = 170.dp)
                    .testTag("storyboard_prompt_input"),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                )
            )
        }

        // Preset Concept Chips
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Quick Inspiration Concepts".localize(appLanguageState),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val presetIdeas = listOf(
                "🚀 Deep Space Discovery" to "Deep space explorers approach an uncharted luminous nebula, where ancient alien ruins pulse with hypnotic harmonic energy.",
                "🏔️ Himalayan Tea Legend" to "An adventurous culinary explorer climbs steep Himalayan ridges searching for the rare mythical blue tea leaf guarded by village monks.",
                "🤖 Cyberpunk 2088 Sleuth" to "A neon-soaked cyberpunk detective pursues a rogue synthetic AI through rainy alleyways in futuristic Tokyo.",
                "☕ Secrets of Coffee" to "From sun-drenched volcanic soil to the golden crema of an artisan espresso cup, here is the untold story of human obsession with coffee.",
                "⚡ 5 Rules of Wealth" to "Five financial discipline laws that turn modest paychecks into million-dollar compounding freedom without stress."
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(presetIdeas) { (title, prompt) ->
                    SuggestionChip(
                        onClick = { onPromptChange(prompt) },
                        label = { Text(title.localize(appLanguageState), fontSize = 11.sp) },
                        shape = RoundedCornerShape(20.dp)
                    )
                }
            }
        }

        // Duration Selection
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Target Video Duration".localize(appLanguageState),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            val durations = listOf(
                15 to "15s (Quick Hook)",
                30 to "30s (Viral Reel)",
                60 to "60s (Cinematic Short)",
                90 to "90s (Epic Story)"
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                durations.forEach { (sec, label) ->
                    val isSelected = selectedDurationSec == sec
                    FilterChip(
                        selected = isSelected,
                        onClick = { onDurationSelect(sec) },
                        label = {
                            Text(
                                text = label.localize(appLanguageState),
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // Visual Style Selection
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Cinematic Visual Style".localize(appLanguageState),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            val styles = listOf("Cinematic 4K", "Cyberpunk Neon", "Anime Manga", "Vintage 35mm", "Nature Documentary")
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(styles) { style ->
                    val isSelected = selectedStyle == style
                    FilterChip(
                        selected = isSelected,
                        onClick = { onStyleSelect(style) },
                        label = { Text(style.localize(appLanguageState), fontSize = 11.sp) },
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // Pacing Selection
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Narrative Pacing & Cuts".localize(appLanguageState),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            val pacings = listOf("High-Energy (3s cuts)", "Dynamic (4-5s cuts)", "Dramatic (6-7s cuts)")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pacings.forEach { p ->
                    val isSelected = selectedPacing == p
                    FilterChip(
                        selected = isSelected,
                        onClick = { onPacingSelect(p) },
                        label = { Text(p.localize(appLanguageState), fontSize = 10.sp) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // Error message if any
        if (errorMessage != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        // Generate Action Button
        Button(
            onClick = onGenerate,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("generate_storyboard_button"),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary
            )
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Generate Smart Storyboard with Gemini".localize(appLanguageState),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun StoryboardGeneratingView(
    stepMessage: String,
    progress: Float,
    appLanguageState: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(64.dp),
                strokeWidth = 5.dp,
                color = MaterialTheme.colorScheme.primary
            )

            Text(
                text = "Gemini AI Storyboard Director at Work".localize(appLanguageState),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = stepMessage.localize(appLanguageState),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .clip(RoundedCornerShape(8.dp)),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun StoryboardResultView(
    storyboard: SmartStoryboard,
    appLanguageState: String,
    editingSceneIndex: Int?,
    onToggleEdit: (Int) -> Unit,
    onUpdateScene: (Int, String, String, Int) -> Unit,
    onApply: () -> Unit,
    onRegenerate: () -> Unit,
    onCopyScript: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            // Storyboard Overview Bar
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = storyboard.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = storyboard.concept,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AssistChip(
                            onClick = {},
                            label = { Text("${storyboard.sceneCount} Scenes".localize(appLanguageState), fontSize = 10.sp) },
                            leadingIcon = { Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(12.dp)) }
                        )
                        AssistChip(
                            onClick = {},
                            label = { Text("${storyboard.totalDurationSeconds}s Total".localize(appLanguageState), fontSize = 10.sp) },
                            leadingIcon = { Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(12.dp)) }
                        )
                        AssistChip(
                            onClick = {},
                            label = { Text(storyboard.style.localize(appLanguageState), fontSize = 10.sp) },
                            leadingIcon = { Icon(Icons.Default.Palette, contentDescription = null, modifier = Modifier.size(12.dp)) }
                        )
                    }
                }
            }

            // Scenes List
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                itemsIndexed(storyboard.scenes) { index, scene ->
                    StoryboardSceneCard(
                        scene = scene,
                        isEditing = editingSceneIndex == index,
                        appLanguageState = appLanguageState,
                        onToggleEdit = { onToggleEdit(index) },
                        onSaveEdit = { narr, vis, dur ->
                            onUpdateScene(scene.sceneNumber, narr, vis, dur)
                            onToggleEdit(index)
                        }
                    )
                }
            }
        }

        // Bottom Action Bar
        Surface(
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onApply,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("apply_storyboard_to_project"),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Apply to Video Project & Load Timeline".localize(appLanguageState),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCopyScript,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Script".localize(appLanguageState), fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = onRegenerate,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("New Prompt".localize(appLanguageState), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryboardSceneCard(
    scene: SmartStoryboardScene,
    isEditing: Boolean,
    appLanguageState: String,
    onToggleEdit: () -> Unit,
    onSaveEdit: (String, String, Int) -> Unit
) {
    var editNarration by remember(scene.narrationText) { mutableStateOf(scene.narrationText) }
    var editVisual by remember(scene.visualDescription) { mutableStateOf(scene.visualDescription) }
    var editDuration by remember(scene.durationSeconds) { mutableIntStateOf(scene.durationSeconds) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header Row: Scene # + Timing Chip + Camera Movement + Edit Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Scene number pill
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Scene ${scene.sceneNumber}".localize(appLanguageState),
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }

                    // Duration badge
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${scene.timeRange} (${scene.durationSeconds}s)",
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp
                        )
                    }
                }

                IconButton(
                    onClick = onToggleEdit,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (isEditing) Icons.Default.Close else Icons.Default.Edit,
                        contentDescription = "Edit Scene".localize(appLanguageState),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Direction chips (Camera + Mood)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (scene.cameraMovement.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "🎥 ${scene.cameraMovement}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }

                if (scene.mood.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "✨ ${scene.mood}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!isEditing) {
                // Visual Content Description (Highlighted Card)
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
                    ),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Visibility,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Suggested Visual Content".localize(appLanguageState),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Text(
                            text = scene.visualDescription,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 16.sp
                        )
                    }
                }

                // Spoken Narration
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.RecordVoiceOver,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Voiceover Narration".localize(appLanguageState),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    Text(
                        text = "\"${scene.narrationText}\"",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Stock Keywords chip
                if (scene.suggestedKeywords.isNotEmpty()) {
                    Text(
                        text = "🔍 Stock Tags: ${scene.suggestedKeywords}",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                }
            } else {
                // In-line Editor Mode
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Edit Voiceover Line".localize(appLanguageState),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedTextField(
                        value = editNarration,
                        onValueChange = { editNarration = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Text(
                        text = "Edit Visual Shot Prompt".localize(appLanguageState),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedTextField(
                        value = editVisual,
                        onValueChange = { editVisual = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Duration: ${editDuration}s",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            IconButton(
                                onClick = { if (editDuration > 2) editDuration-- },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Remove, contentDescription = "Decrease")
                            }
                            IconButton(
                                onClick = { if (editDuration < 15) editDuration++ },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "Increase")
                            }
                        }

                        Button(
                            onClick = {
                                onSaveEdit(editNarration, editVisual, editDuration)
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Save".localize(appLanguageState), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
