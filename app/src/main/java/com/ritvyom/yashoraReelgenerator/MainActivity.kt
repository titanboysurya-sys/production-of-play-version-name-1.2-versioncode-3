package com.ritvyom.yashoraReelgenerator

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import com.ritvyom.yashoraReelgenerator.presentation.screens.*
import com.ritvyom.yashoraReelgenerator.presentation.components.LottieVideoSynthesisAnimation
import com.ritvyom.yashoraReelgenerator.presentation.components.LottieApiProcessingAnimation
import com.ritvyom.yashoraReelgenerator.presentation.components.LottieLinearProgressBar
import com.ritvyom.yashoraReelgenerator.presentation.viewmodels.MainViewModel
import com.ritvyom.yashoraReelgenerator.presentation.utils.localize
import com.ritvyom.yashoraReelgenerator.ui.theme.YashoraTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Firebase App Check initialization for Firebase AI Logic / Vertex AI attestation
        com.ritvyom.yashoraReelgenerator.presentation.utils.configureAppCheck(this, intent)

        // Audio Manager initialization (safely guarded)
        try {
            com.ritvyom.yashoraReelgenerator.presentation.utils.AudioManager.initialize(this)
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "AudioManager initialization skipped: ${e.message}")
        }

        // Gather GDPR / EEA / UK UMP consent (if required) and initialize AdMob + Meta Audience Network mediation
        com.ritvyom.yashoraReelgenerator.presentation.components.AdConsentManager
            .requestConsentAndInitializeAds(this)

        if (intent?.getBooleanExtra(com.ritvyom.yashoraReelgenerator.presentation.utils.NotificationHelper.EXTRA_RESUME_EXPORT, false) == true) {
            if (viewModel.isExporting.value) {
                viewModel.isExportingMinimized.value = false
            }
        }

        setContent {
            val appThemeState by viewModel.appTheme.collectAsState()
            val appLanguageState by viewModel.appLanguage.collectAsState()

            val isExporting by viewModel.isExporting.collectAsState()
            val isExportingMinimized by viewModel.isExportingMinimized.collectAsState()
            val completedExportResult by viewModel.completedExportResult.collectAsState()
            val interruptedExportInfo by com.ritvyom.yashoraReelgenerator.presentation.utils.BackgroundExportCoordinator.interruptedExportInfo.collectAsState()

            val isImportingTemplate by viewModel.isImportingTemplate.collectAsState()
            val isImportingTemplateMinimized by viewModel.isImportingTemplateMinimized.collectAsState()
            val importTemplateProgress by viewModel.importTemplateProgress.collectAsState()
            val importTemplateStatus by viewModel.importTemplateStatus.collectAsState()
            val importingTemplateTitle by viewModel.importingTemplateTitle.collectAsState()

            LaunchedEffect(Unit) {
                viewModel.templateImportCompleteEvent.collect { createdProject ->
                    Toast.makeText(this@MainActivity, "Template loaded into Studio!".localize(appLanguageState), Toast.LENGTH_SHORT).show()
                }
            }

            val activity = androidx.activity.compose.LocalActivity.current
            DisposableEffect(isExporting) {
                if (isExporting) {
                    activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose {
                    activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            YashoraTheme(themeName = appThemeState) {
                val hasActiveOrFinishedExport = viewModel.isExporting.value ||
                    viewModel.completedExportResult.value != null ||
                    interruptedExportInfo != null
                val isActivelyEditing = hasActiveOrFinishedExport || viewModel.activeProject.value != null

                // Reactive Backstack Navigation Controller (survives rotation & config changes)
                var currentScreen by androidx.compose.runtime.saveable.rememberSaveable {
                    mutableStateOf(if (isActivelyEditing) "Editor" else "Splash")
                }
                
                // Track backstack for nested routes
                val backstack = androidx.compose.runtime.saveable.rememberSaveable(
                    saver = androidx.compose.runtime.saveable.listSaver(
                        save = { it.toList() },
                        restore = { list -> mutableStateListOf<String>().apply { addAll(list) } }
                    )
                ) {
                    if (isActivelyEditing) mutableStateListOf("Home", "Editor") else mutableStateListOf("Splash")
                }

                // If user switched apps during export and returned (while still exporting, just completed, or recovering), open Editor directly
                LaunchedEffect(isExporting, completedExportResult, interruptedExportInfo) {
                    if (isExporting || completedExportResult != null || interruptedExportInfo != null) {
                        val coord = com.ritvyom.yashoraReelgenerator.presentation.utils.BackgroundExportCoordinator
                        if (viewModel.activeProject.value == null) {
                            (completedExportResult?.project ?: coord.activeExportProject.value)?.let {
                                viewModel.activeProject.value = it
                            }
                        }
                        if (viewModel.activeScenes.value.isEmpty()) {
                            val scenesToRestore = completedExportResult?.scenes?.takeIf { it.isNotEmpty() }
                                ?: coord.activeExportScenes.value
                            if (scenesToRestore.isNotEmpty()) {
                                viewModel.activeScenes.value = scenesToRestore
                            }
                        }
                        if (currentScreen == "Splash" || currentScreen == "Home") {
                            currentScreen = "Editor"
                            backstack.clear()
                            backstack.add("Home")
                            backstack.add("Editor")
                        }
                    }
                }
                val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
                val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

                fun navigateTo(screen: String) {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    if (backstack.lastOrNull() == screen) return
                    backstack.add(screen)
                    currentScreen = screen
                }

                fun navigateBack() {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    if (backstack.size > 1) {
                        backstack.removeAt(backstack.lastIndex)
                        currentScreen = backstack.last()
                    }
                }

                // Intercept back presses on all screens deeper than Splash or Home
                BackHandler(enabled = currentScreen != "Splash" && currentScreen != "Home") {
                    navigateBack()
                }

                // Intercept back presses on Home screen to return to Home tab if on another tab
                val bottomTabSelected by viewModel.bottomTabSelected.collectAsState()
                BackHandler(enabled = currentScreen == "Home" && bottomTabSelected != "Home") {
                    if (!viewModel.popTabHistory()) {
                        viewModel.changeTab("Home")
                    }
                }

                val snackbarHostState = remember { SnackbarHostState() }
                val isOnline by com.ritvyom.yashoraReelgenerator.presentation.utils.NetworkUtils.isOnlineState.collectAsState()
                var hadLostConnection by remember { mutableStateOf(false) }

                LaunchedEffect(isOnline) {
                    if (!isOnline) {
                        hadLostConnection = true
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = "Internet connection lost. Reconnect to generate AI scripts & reels.".localize(appLanguageState),
                            actionLabel = "Dismiss".localize(appLanguageState),
                            duration = SnackbarDuration.Indefinite
                        )
                    } else if (hadLostConnection) {
                        hadLostConnection = false
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = "Back online. Ready to generate reels.".localize(appLanguageState),
                            duration = SnackbarDuration.Short
                        )
                    }
                }

                LaunchedEffect(Unit) {
                    com.ritvyom.yashoraReelgenerator.presentation.utils.NetworkUtils.offlineBlockedEvent.collect { msg ->
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            message = msg.localize(appLanguageState),
                            actionLabel = "OK".localize(appLanguageState),
                            duration = SnackbarDuration.Short
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.systemBars)
                        .imePadding()
                ) {
                    Crossfade(targetState = currentScreen, label = "ScreenTransition") { screen ->
                        when (screen) {
                            "Splash" -> {
                                SplashPage(
                                    onSplashFinished = {
                                        if (viewModel.isExporting.value ||
                                            viewModel.completedExportResult.value != null ||
                                            com.ritvyom.yashoraReelgenerator.presentation.utils.BackgroundExportCoordinator.interruptedExportInfo.value != null ||
                                            viewModel.activeProject.value != null
                                        ) {
                                            currentScreen = "Editor"
                                            backstack.clear()
                                            backstack.add("Home")
                                            backstack.add("Editor")
                                        } else {
                                            currentScreen = "Home"
                                            backstack.clear()
                                            backstack.add("Home")
                                        }
                                    }
                                )
                            }
                            "Home" -> {
                                HomeScreen(
                                    viewModel = viewModel,
                                    onCreateNewProject = {
                                        viewModel.clearActiveProject()
                                        navigateTo("ScriptConfig")
                                    },
                                    onOpenProject = { project ->
                                        viewModel.loadProject(project)
                                        navigateTo("Editor")
                                    },
                                    onOpenSettings = {
                                        navigateTo("Settings")
                                    },
                                    onDirectEditProjectCreated = {
                                        navigateTo("Editor")
                                    },
                                    onOpenScriptGenerator = {
                                        navigateTo("ScriptGenerator")
                                    },
                                    onOpenVoiceProvider = {
                                        navigateTo("VoxElevenVoiceProvider")
                                    },
                                    onOpenManualStudio = {
                                        navigateTo("ManualStudio")
                                    }
                                )
                            }
                            "ManualStudio" -> {
                                ManualStudioScreen(
                                    viewModel = viewModel,
                                    appLanguageState = appLanguageState,
                                    onBack = {
                                        navigateBack()
                                    },
                                    onOpenEditor = { project ->
                                        navigateTo("Editor")
                                    },
                                    onNavigateToGeneration = {
                                        navigateTo("Generation")
                                    }
                                )
                            }
                            "ScriptGenerator" -> {
                                ScriptGeneratorScreen(
                                    appLanguageState = appLanguageState,
                                    onBack = {
                                        navigateBack()
                                    },
                                    onLanguageSynced = { lang ->
                                        viewModel.setUnifiedLanguage(lang)
                                    },
                                    onSendToVideoPipeline = { scriptText, topic ->
                                        viewModel.scriptText.value = scriptText
                                        viewModel.topicContext.value = topic
                                        navigateTo("ScriptConfig")
                                    }
                                )
                            }
                            "ScriptConfig" -> {
                                ScriptAndConfigScreen(
                                    viewModel = viewModel,
                                    onBack = {
                                        navigateBack()
                                    },
                                    onNavigateToGeneration = {
                                        navigateTo("Generation")
                                    },
                                    onOpenScriptGenerator = {
                                        navigateTo("ScriptGenerator")
                                    },
                                    onOpenVoiceProvider = {
                                        navigateTo("VoxElevenVoiceProvider")
                                    }
                                )
                            }
                            "Generation" -> {
                                GenerationPipelineScreen(
                                    viewModel = viewModel,
                                    onComplete = {
                                        // Remove "Generation" and "ScriptConfig" from stack to return to Home on Editor backpress
                                        backstack.clear()
                                        backstack.add("Home")
                                        navigateTo("Editor")
                                    },
                                    onCancel = {
                                        viewModel.cancelGeneration()
                                        navigateBack()
                                    }
                                )
                            }
                            "Editor" -> {
                                VideoEditorScreen(
                                    viewModel = viewModel,
                                    onBack = {
                                        navigateBack()
                                    },
                                    onNavigateToConfig = {
                                        navigateTo("ScriptConfig")
                                    },
                                    onNavigateToPreview = {
                                        navigateTo("VideoPlayerPreview")
                                    },
                                    onExportFinished = {
                                        // Trigger small TTS confirmation
                                        viewModel.speakText("Video export complete. File saved to downloads directory.".localize(appLanguageState))
                                        currentScreen = "Home"
                                        backstack.clear()
                                        backstack.add("Home")
                                    }
                                )
                            }
                            "VideoPlayerPreview" -> {
                                VideoPlayerPreviewScreen(
                                    viewModel = viewModel,
                                    appLanguageState = appLanguageState,
                                    onBack = {
                                        navigateBack()
                                    },
                                    onProceedToExport = {
                                        viewModel.exportVideo(
                                            onExportComplete = {
                                                viewModel.consumeCompletedExportResult()
                                                viewModel.speakText("Video export complete. File saved to downloads directory.".localize(appLanguageState))
                                                currentScreen = "Home"
                                                backstack.clear()
                                                backstack.add("Home")
                                            }
                                        )
                                    }
                                )
                            }
                            "Settings" -> {
                                SettingsScreen(
                                    viewModel = viewModel,
                                    onBack = {
                                        navigateBack()
                                    },
                                    onOpenVoiceProvider = {
                                        navigateTo("VoxElevenVoiceProvider")
                                    }
                                )
                            }
                            "VoxElevenVoiceProvider" -> {
                                VoxElevenVoiceProviderScreen(
                                    viewModel = viewModel,
                                    onBack = {
                                        navigateBack()
                                    }
                                )
                            }
                        }
                    }

                    var showCancelExportConfirmDialog by remember { mutableStateOf(false) }

                    if (showCancelExportConfirmDialog) {
                        AlertDialog(
                            onDismissRequest = { showCancelExportConfirmDialog = false },
                            title = {
                                Text(
                                    text = "Cancel Export?".localize(appLanguageState),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            },
                            text = {
                                Text(
                                    text = "Are you sure you want to cancel exporting the video?".localize(appLanguageState),
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        showCancelExportConfirmDialog = false
                                        viewModel.cancelExport()
                                    }
                                ) {
                                    Text(
                                        text = "Yes, Cancel".localize(appLanguageState),
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showCancelExportConfirmDialog = false }
                                ) {
                                    Text(
                                        text = "No, Continue".localize(appLanguageState),
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            },
                            containerColor = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(20.dp)
                        )
                    }

                    // Floating background progress overlay bar (isolated scope prevents root recomposition on progress ticks)
                    if (isExporting && isExportingMinimized) {
                        FloatingBackgroundExportBanner(
                            viewModel = viewModel,
                            appLanguageState = appLanguageState,
                            onMaximize = {
                                viewModel.isExportingMinimized.value = false
                                if (currentScreen != "Editor") {
                                    navigateTo("Editor")
                                }
                            },
                            onCancel = { showCancelExportConfirmDialog = true },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }

                    // Floating background template downloading overlay bar
                    if (isImportingTemplate && isImportingTemplateMinimized) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surface
                            ),
                            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = if (isExporting && isExportingMinimized) 105.dp else 24.dp)
                                .navigationBarsPadding()
                                .border(
                                    width = 1.5.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(16.dp)
                                )
                                .clickable {
                                    viewModel.isImportingTemplateMinimized.value = false
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        LottieApiProcessingAnimation(
                                            sizeDp = 34.dp,
                                            speed = 1.2f
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = if (importingTemplateTitle.isNotBlank()) importingTemplateTitle else "Downloading Template...".localize(appLanguageState),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${(importTemplateProgress * 100).toInt()}% • " + importTemplateStatus.localize(appLanguageState),
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Medium,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Maximize button
                                        IconButton(
                                            onClick = {
                                                viewModel.isImportingTemplateMinimized.value = false
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Fullscreen,
                                                contentDescription = "Maximize",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        
                                        // Cancel button
                                        IconButton(
                                            onClick = {
                                                viewModel.cancelImportTemplate()
                                                Toast.makeText(this@MainActivity, "Template download cancelled".localize(appLanguageState), Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Cancel",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                                
                                Spacer(modifier = Modifier.height(10.dp))
                                
                                // Lottie-enhanced linear progress bar
                                LottieLinearProgressBar(
                                    progress = importTemplateProgress,
                                    height = 5.dp,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                    brushColors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                                )
                            }
                        }
                    }

                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) { data ->
                        Snackbar(
                            snackbarData = data,
                            shape = RoundedCornerShape(14.dp),
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            actionColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(com.ritvyom.yashoraReelgenerator.presentation.utils.NotificationHelper.EXTRA_RESUME_EXPORT, false)) {
            if (viewModel.isExporting.value) {
                viewModel.isExportingMinimized.value = false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            if (com.ritvyom.yashoraReelgenerator.presentation.components.AdConsentManager.canRequestAds(this)) {
                com.ritvyom.yashoraReelgenerator.presentation.components.RewardedInterstitialAdManager.preloadAllIfInitialized(this)
            }
        } catch (e: Throwable) {
            android.util.Log.w("MainActivity", "Ad resume preload skipped: ${e.message}")
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            android.util.Log.d("MainActivity", "Activity onPause -> stopping playback and scheduling async auto-save")
            viewModel.stopAllPlayback()
            viewModel.flushAutoSaveToDataStore()
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Error in onPause", e)
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            android.util.Log.d("MainActivity", "Activity onStop -> stopping playback and scheduling async auto-save")
            viewModel.stopAllPlayback()
            viewModel.flushAutoSaveToDataStore()
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Error in onStop", e)
        }
    }
}

@Composable
private fun FloatingBackgroundExportBanner(
    viewModel: MainViewModel,
    appLanguageState: String,
    onMaximize: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val exportProgress by viewModel.exportProgress.collectAsState()
    val exportStatus by viewModel.exportStatus.collectAsState()
    val exportEtaFormatted by viewModel.exportEtaFormatted.collectAsState()

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 12.dp),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp)
            .navigationBarsPadding()
            .border(
                width = 1.5.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                shape = RoundedCornerShape(16.dp)
            )
            .clickable { onMaximize() }
    ) {
        Column(
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    LottieVideoSynthesisAnimation(
                        sizeDp = 34.dp,
                        speed = 1.3f
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Saving Video in Background...".localize(appLanguageState),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                        val etaText = exportEtaFormatted?.let { " • " + it.localize(appLanguageState) } ?: ""
                        Text(
                            text = "${(exportProgress * 100).toInt()}%$etaText • " + exportStatus.localize(appLanguageState),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onMaximize,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Fullscreen,
                            contentDescription = "Maximize",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LottieLinearProgressBar(
                progress = exportProgress,
                height = 5.dp,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                brushColors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
            )
        }
    }
}
