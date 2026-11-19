package com.ritvyom.yashoraReelgenerator.presentation.components.editor

import android.app.Application
import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize
import com.ritvyom.yashoraReelgenerator.presentation.viewmodels.MainViewModel
import java.io.File
import java.io.FileOutputStream

private val StudioPurple = Color(0xFF8B5CF6)
private val StudioCyan = Color(0xFF06B6D4)
private val StudioOrange = Color(0xFFFF6D00)
private val StudioDarkCard = Color(0xFF1E1E2A)
private val StudioDarkBg = Color(0xFF13131A)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioAndMusicStudioSheet(
    viewModel: MainViewModel,
    currentScene: Scene,
    appLanguage: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    // Voiceover states
    val isMasterVoiceEnabled by viewModel.isMasterVoiceEnabled.collectAsState()
    val voiceVolume by viewModel.voiceVolume.collectAsState()
    val customMasterVoicePath by viewModel.customMasterVoicePath.collectAsState()
    val customMasterVoiceName by viewModel.customMasterVoiceName.collectAsState()
    val latestMasterVoiceoverPath by viewModel.latestMasterVoiceoverPath.collectAsState()

    // Background music states
    val isBgMusicEnabled by viewModel.isBgMusicEnabled.collectAsState()
    val bgMusicVolume by viewModel.bgMusicVolume.collectAsState()
    val bgMusicCategory by viewModel.bgMusicCategory.collectAsState()
    val customBgMusicPath by viewModel.customBgMusicPath.collectAsState()
    val customBgMusicName by viewModel.customBgMusicName.collectAsState()

    // Subtitles state
    val isSubtitlesEnabled by viewModel.isSubtitlesEnabled.collectAsState()

    // Audio Crossfade states
    val isAudioCrossfadeEnabled by viewModel.isAudioCrossfadeEnabled.collectAsState()
    val audioCrossfadeDurationMs by viewModel.audioCrossfadeDurationMs.collectAsState()

    // Active sub-tab: 0 = Voiceover Track, 1 = Background Music, 2 = Audio Mixer & Settings
    var activeTab by remember { mutableIntStateOf(0) }

    // Media Player for Voice Preview
    var isPlayingVoice by remember { mutableStateOf(false) }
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

    // Resolving Voice File
    val effectiveVoiceFile: File? = remember(customMasterVoicePath, latestMasterVoiceoverPath) {
        val path = customMasterVoicePath ?: latestMasterVoiceoverPath ?: return@remember null
        val f = File(path)
        if (f.exists() && f.length() > 44) f else null
    }

    // File Picker for Phone Background Music
    val bgMusicPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val fileName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    cursor.moveToFirst()
                    cursor.getString(nameIndex)
                } ?: "Custom_Track.mp3"

                val musicFolder = File(context.filesDir, "imported_music").apply { if (!exists()) mkdirs() }
                val targetFile = File(musicFolder, "bgm_${System.currentTimeMillis()}_$fileName")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                }
                viewModel.setCustomBgMusic(targetFile.absolutePath, fileName)
                Toast.makeText(context, "Music track imported: $fileName".localize(appLanguage), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Failed to import music file".localize(appLanguage), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // File Picker for Phone Voiceover
    val voicePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val fileName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    cursor.moveToFirst()
                    cursor.getString(nameIndex)
                } ?: "My_Voiceover.wav"

                val voiceFolder = File(context.filesDir, "imported_voice").apply { if (!exists()) mkdirs() }
                val targetFile = File(voiceFolder, "voice_${System.currentTimeMillis()}_$fileName")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        input.copyTo(output)
                    }
                }
                viewModel.setCustomMasterVoice(targetFile.absolutePath, fileName)
                Toast.makeText(context, "Voiceover imported: $fileName".localize(appLanguage), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Failed to import voiceover file".localize(appLanguage), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val curatedGenres = remember {
        listOf(
            "Cinematic" to "🎬",
            "Upbeat" to "⚡",
            "Lofi Chill" to "☕",
            "Motivational" to "🔥",
            "Emotional" to "❤️",
            "Happy" to "☀️",
            "Acoustic" to "🎸",
            "Technology" to "💻",
            "Ambient" to "🌌",
            "None" to "🔇"
        )
    }

    ModalBottomSheet(
        onDismissRequest = {
            try { previewPlayer?.stop(); previewPlayer?.release() } catch (e: Exception) {}
            onDismiss()
        },
        containerColor = StudioDarkBg,
        tonalElevation = 10.dp,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(StudioPurple.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = StudioPurple,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Audio & Music Studio".localize(appLanguage),
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Voiceover, Background Music & Volume Mix".localize(appLanguage),
                            color = Color.LightGray,
                            fontSize = 11.sp
                        )
                    }
                }

                Button(
                    onClick = {
                        try { previewPlayer?.stop(); previewPlayer?.release() } catch (e: Exception) {}
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StudioPurple),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Done".localize(appLanguage), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Tab Row
            TabRow(
                selectedTabIndex = activeTab,
                containerColor = StudioDarkCard,
                contentColor = StudioPurple,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[activeTab]),
                        color = StudioPurple
                    )
                }
            ) {
                Tab(
                    selected = activeTab == 0,
                    onClick = { activeTab = 0 },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🎙️ " + "Voiceover".localize(appLanguage), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                )
                Tab(
                    selected = activeTab == 1,
                    onClick = { activeTab = 1 },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🎵 " + "BG Music".localize(appLanguage), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                )
                Tab(
                    selected = activeTab == 2,
                    onClick = { activeTab = 2 },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("⏱️ " + "Timeline".localize(appLanguage), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                )
                Tab(
                    selected = activeTab == 3,
                    onClick = { activeTab = 3 },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🎛️ " + "Mixer & Subs".localize(appLanguage), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            when (activeTab) {
                // ==========================================
                // TAB 0: VOICEOVER TRACK
                // ==========================================
                0 -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioDarkCard),
                        border = BorderStroke(1.dp, StudioPurple.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            // File Info & Play Preview
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = null,
                                        tint = StudioPurple,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = customMasterVoiceName ?: if (effectiveVoiceFile != null) "Full Timeline Master Voiceover" else "AI Generated Speech",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (effectiveVoiceFile != null) "Audio file ready (${(effectiveVoiceFile.length() / 1024)} KB)" else "No voice track active",
                                            color = if (effectiveVoiceFile != null) Color(0xFF10B981) else Color.Gray,
                                            fontSize = 10.sp
                                        )
                                    }
                                }

                                // Play Preview Button
                                if (effectiveVoiceFile != null) {
                                    IconButton(
                                        onClick = {
                                            if (isPlayingVoice) {
                                                try {
                                                    previewPlayer?.stop()
                                                    previewPlayer?.release()
                                                    previewPlayer = null
                                                } catch (e: Exception) {}
                                                isPlayingVoice = false
                                            } else {
                                                try {
                                                    previewPlayer?.release()
                                                    previewPlayer = MediaPlayer().apply {
                                                        setDataSource(effectiveVoiceFile.absolutePath)
                                                        setOnCompletionListener {
                                                            isPlayingVoice = false
                                                        }
                                                        prepare()
                                                        start()
                                                    }
                                                    isPlayingVoice = true
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, "Cannot preview voice audio", Toast.LENGTH_SHORT).show()
                                                    isPlayingVoice = false
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .size(36.dp)
                                            .background(StudioPurple.copy(alpha = 0.25f), CircleShape)
                                    ) {
                                        Icon(
                                            imageVector = if (isPlayingVoice) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = "Preview Voice",
                                            tint = StudioPurple
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))
                            HorizontalDivider(color = Color(0xFF2A2A3A))
                            Spacer(modifier = Modifier.height(12.dp))

                            // Voice Volume Slider
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.VolumeUp, contentDescription = null, tint = StudioPurple, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Voiceover Volume".localize(appLanguage), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Text(
                                    text = if (isMasterVoiceEnabled) "${(voiceVolume * 100).toInt()}%" else "MUTED",
                                    color = if (isMasterVoiceEnabled) StudioPurple else Color.Red,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Slider(
                                value = voiceVolume,
                                onValueChange = { viewModel.setMasterVoiceVolume(it) },
                                valueRange = 0f..2.0f,
                                enabled = isMasterVoiceEnabled,
                                colors = SliderDefaults.colors(
                                    thumbColor = StudioPurple,
                                    activeTrackColor = StudioPurple,
                                    inactiveTrackColor = Color(0xFF333348)
                                )
                            )

                            // Mute Switch
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Enable Voiceover in Video".localize(appLanguage), color = Color.LightGray, fontSize = 12.sp)
                                Switch(
                                    checked = isMasterVoiceEnabled,
                                    onCheckedChange = { viewModel.setMasterVoiceEnabled(it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = StudioPurple,
                                        checkedTrackColor = StudioPurple.copy(alpha = 0.5f)
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            // Action buttons: Import Voice & Clear Voice
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { voicePickerLauncher.launch("audio/*") },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2D2644)),
                                    border = BorderStroke(1.dp, StudioPurple.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(vertical = 8.dp)
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = StudioPurple)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Import Voice".localize(appLanguage), fontSize = 11.sp, color = Color.White, fontWeight = FontWeight.Bold)
                                }

                                if (customMasterVoicePath != null) {
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.clearCustomMasterVoice()
                                            Toast.makeText(context, "Custom voice cleared", Toast.LENGTH_SHORT).show()
                                        },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.Red),
                                        border = BorderStroke(1.dp, Color.Red.copy(alpha = 0.5f)),
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(vertical = 8.dp, horizontal = 10.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete Voice", modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Clear".localize(appLanguage), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                // ==========================================
                // TAB 1: BACKGROUND MUSIC TRACK
                // ==========================================
                1 -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StudioDarkCard),
                        border = BorderStroke(1.dp, StudioCyan.copy(alpha = 0.4f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            // Current Music Header
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.MusicNote,
                                        contentDescription = null,
                                        tint = StudioCyan,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = customBgMusicName ?: "Genre: $bgMusicCategory",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (isBgMusicEnabled && !bgMusicCategory.equals("None", ignoreCase = true)) "Background Music Active" else "Music Muted / Disabled",
                                            color = if (isBgMusicEnabled && !bgMusicCategory.equals("None", ignoreCase = true)) StudioCyan else Color.Gray,
                                            fontSize = 10.sp
                                        )
                                    }
                                }

                                if (customBgMusicPath != null) {
                                    IconButton(
                                        onClick = {
                                            viewModel.clearCustomBgMusic()
                                            Toast.makeText(context, "Custom music removed".localize(appLanguage), Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Remove Custom Music", tint = Color.Red, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))
                            HorizontalDivider(color = Color(0xFF2A2A3A))
                            Spacer(modifier = Modifier.height(12.dp))

                            // Music Volume Slider
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.VolumeUp, contentDescription = null, tint = StudioCyan, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Music Volume Level".localize(appLanguage), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Text(
                                    text = if (isBgMusicEnabled) "${(bgMusicVolume * 100).toInt()}%" else "MUTED",
                                    color = if (isBgMusicEnabled) StudioCyan else Color.Red,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Slider(
                                value = bgMusicVolume,
                                onValueChange = { viewModel.setBgMusicVolume(it) },
                                valueRange = 0f..2.0f,
                                enabled = isBgMusicEnabled,
                                colors = SliderDefaults.colors(
                                    thumbColor = StudioCyan,
                                    activeTrackColor = StudioCyan,
                                    inactiveTrackColor = Color(0xFF333348)
                                )
                            )

                            // Mute Music Switch
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Enable Background Music".localize(appLanguage), color = Color.LightGray, fontSize = 12.sp)
                                Switch(
                                    checked = isBgMusicEnabled,
                                    onCheckedChange = { viewModel.setBgMusicEnabled(it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = StudioCyan,
                                        checkedTrackColor = StudioCyan.copy(alpha = 0.5f)
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Import Custom Music Button
                            Button(
                                onClick = { bgMusicPickerLauncher.launch("audio/*") },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = StudioCyan.copy(alpha = 0.2f)),
                                border = BorderStroke(1.dp, StudioCyan),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = StudioCyan, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Import Music From Phone".localize(appLanguage), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            Text("Select Curated Sound Genre:".localize(appLanguage), color = Color.LightGray, fontSize = 11.sp)
                            Spacer(modifier = Modifier.height(8.dp))

                            // Curated Genre Selection Chips
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(curatedGenres) { (genre, icon) ->
                                    val isSelected = bgMusicCategory.equals(genre, ignoreCase = true) && customBgMusicPath == null
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            viewModel.bgMusicCategory.value = genre
                                            viewModel.clearCustomBgMusic()
                                            viewModel.setBgMusicEnabled(genre != "None")
                                            Toast.makeText(context, "Selected genre: $genre", Toast.LENGTH_SHORT).show()
                                        },
                                        label = {
                                            Text("$icon $genre", fontSize = 11.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = StudioCyan.copy(alpha = 0.3f),
                                            selectedLabelColor = Color.White,
                                            containerColor = Color(0xFF222230),
                                            labelColor = Color.LightGray
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            borderColor = if (isSelected) StudioCyan else Color(0xFF383848),
                                            selectedBorderColor = StudioCyan,
                                            enabled = true,
                                            selected = isSelected
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                // ==========================================
                // TAB 2: VISUAL AUDIO TIMELINE
                // ==========================================
                2 -> {
                    var timelineScrubMs by remember { mutableLongStateOf(0L) }
                    val activeScenes = viewModel.activeScenes.collectAsState().value
                    VisualAudioTimeline(
                        viewModel = viewModel,
                        scenes = activeScenes,
                        currentPlaybackTimeMs = timelineScrubMs,
                        totalDurationSeconds = activeScenes.sumOf { it.durationSeconds }.coerceAtLeast(1),
                        appLanguage = appLanguage,
                        onScrubTime = { timelineScrubMs = it },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // ==========================================
                // TAB 3: AUDIO MIXER & SUBTITLES
                // ==========================================
                3 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        // Master Audio Balance Card
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = StudioDarkCard),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color(0xFF333348))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Multi-Track Volume Balance".localize(appLanguage), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)

                                // Track 1: Voice
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("🎙️", fontSize = 14.sp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Voiceover:".localize(appLanguage), color = Color.LightGray, fontSize = 12.sp)
                                    }
                                    Text("${(voiceVolume * 100).toInt()}%", color = StudioPurple, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Slider(
                                    value = voiceVolume,
                                    onValueChange = { viewModel.setMasterVoiceVolume(it) },
                                    valueRange = 0f..2.0f,
                                    enabled = isMasterVoiceEnabled,
                                    colors = SliderDefaults.colors(thumbColor = StudioPurple, activeTrackColor = StudioPurple)
                                )

                                // Track 2: Music
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("🎵", fontSize = 14.sp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("BG Music:".localize(appLanguage), color = Color.LightGray, fontSize = 12.sp)
                                    }
                                    Text("${(bgMusicVolume * 100).toInt()}%", color = StudioCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Slider(
                                    value = bgMusicVolume,
                                    onValueChange = { viewModel.setBgMusicVolume(it) },
                                    valueRange = 0f..2.0f,
                                    enabled = isBgMusicEnabled,
                                    colors = SliderDefaults.colors(thumbColor = StudioCyan, activeTrackColor = StudioCyan)
                                )

                                // Track 3: Original Clip Video Sound
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("📹", fontSize = 14.sp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Active Clip Video Sound:".localize(appLanguage), color = Color.LightGray, fontSize = 12.sp)
                                    }
                                    Text("${(currentScene.volume * 100).toInt()}%", color = StudioOrange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Slider(
                                    value = currentScene.volume,
                                    onValueChange = { viewModel.editSceneVolume(viewModel.selectedSceneIndex.value, it) },
                                    valueRange = 0f..2.0f,
                                    colors = SliderDefaults.colors(thumbColor = StudioOrange, activeTrackColor = StudioOrange)
                                )
                            }
                        }

                        // Audio Crossfade & Scene Transition Card
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = StudioDarkCard),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isAudioCrossfadeEnabled) StudioCyan.copy(alpha = 0.5f) else Color(0xFF333348)
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Surface(
                                            color = if (isAudioCrossfadeEnabled) StudioCyan.copy(alpha = 0.2f) else Color(0xFF2A2A3A),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.GraphicEq,
                                                    contentDescription = null,
                                                    tint = if (isAudioCrossfadeEnabled) StudioCyan else Color.Gray,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = "Scene Audio Crossfade".localize(appLanguage),
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "Smooth Voice & Music Transitions between Scenes".localize(appLanguage),
                                                color = Color.LightGray,
                                                fontSize = 10.5.sp
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = isAudioCrossfadeEnabled,
                                        onCheckedChange = { viewModel.setAudioCrossfadeEnabled(it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = StudioCyan
                                        )
                                    )
                                }

                                if (isAudioCrossfadeEnabled) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Crossfade Duration:".localize(appLanguage),
                                            color = Color.LightGray,
                                            fontSize = 12.sp
                                        )
                                        Surface(
                                            color = StudioCyan.copy(alpha = 0.18f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "$audioCrossfadeDurationMs ms (Equal-Power)",
                                                color = StudioCyan,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    Slider(
                                        value = audioCrossfadeDurationMs.toFloat(),
                                        onValueChange = { viewModel.setAudioCrossfadeDurationMs(it.toInt()) },
                                        valueRange = 50f..500f,
                                        steps = 8,
                                        colors = SliderDefaults.colors(
                                            thumbColor = StudioCyan,
                                            activeTrackColor = StudioCyan
                                        )
                                    )

                                    // Quick Duration Preset Chips
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val presets = listOf(
                                            100 to "100ms",
                                            180 to "180ms",
                                            250 to "250ms",
                                            400 to "400ms"
                                        )
                                        presets.forEach { (ms, label) ->
                                            val isSelected = audioCrossfadeDurationMs == ms
                                            FilterChip(
                                                selected = isSelected,
                                                onClick = { viewModel.setAudioCrossfadeDurationMs(ms) },
                                                label = { Text(label, fontSize = 10.5.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = StudioCyan.copy(alpha = 0.35f),
                                                    selectedLabelColor = Color.White,
                                                    containerColor = Color(0xFF222230),
                                                    labelColor = Color.LightGray
                                                ),
                                                border = FilterChipDefaults.filterChipBorder(
                                                    borderColor = if (isSelected) StudioCyan else Color(0xFF383848),
                                                    selectedBorderColor = StudioCyan,
                                                    enabled = true,
                                                    selected = isSelected
                                                )
                                            )
                                        }
                                    }

                                    // Informative note on Constant-Power acoustic law
                                    Surface(
                                        color = Color(0xFF141F2B),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, StudioCyan.copy(alpha = 0.25f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("⚡", fontSize = 12.sp)
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "Equal-power S-curve crossfades eliminate pops, clicks, and sudden volume jumps when scenes change.".localize(appLanguage),
                                                color = Color(0xFFB0D5FF),
                                                fontSize = 10.sp,
                                                lineHeight = 13.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Subtitle / Caption Master Toggle Card
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = if (isSubtitlesEnabled) StudioDarkCard else Color(0xFF20161E)),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isSubtitlesEnabled) Color(0xFF10B981).copy(alpha = 0.5f) else Color(0xFFEF4444).copy(alpha = 0.5f)
                            )
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(
                                            imageVector = Icons.Default.Subtitles,
                                            contentDescription = null,
                                            tint = if (isSubtitlesEnabled) Color(0xFF10B981) else Color(0xFFEF4444),
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = "Show Captions / Subtitles in Video".localize(appLanguage),
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = if (isSubtitlesEnabled) "Captions are ON and will be burned into the final export".localize(appLanguage)
                                                       else "Captions are OFF. Clean video will export with no text overlays".localize(appLanguage),
                                                color = if (isSubtitlesEnabled) Color(0xFF10B981) else Color(0xFFEF4444),
                                                fontSize = 10.sp
                                            )
                                        }
                                    }

                                    Switch(
                                        checked = isSubtitlesEnabled,
                                        onCheckedChange = {
                                            viewModel.setSubtitlesEnabled(it)
                                            Toast.makeText(
                                                context,
                                                if (it) "Subtitles enabled".localize(appLanguage) else "Subtitles disabled for video export".localize(appLanguage),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color(0xFF10B981),
                                            checkedTrackColor = Color(0xFF10B981).copy(alpha = 0.5f),
                                            uncheckedThumbColor = Color(0xFFEF4444),
                                            uncheckedTrackColor = Color(0xFFEF4444).copy(alpha = 0.3f)
                                        )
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
