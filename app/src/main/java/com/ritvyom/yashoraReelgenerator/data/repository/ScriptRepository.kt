package com.ritvyom.yashoraReelgenerator.data.repository

import android.content.Context
import com.ritvyom.yashoraReelgenerator.BuildConfig
import com.ritvyom.yashoraReelgenerator.data.local.dao.ScriptDao
import com.ritvyom.yashoraReelgenerator.data.local.PreferencesManager
import com.ritvyom.yashoraReelgenerator.data.local.LocalStorageScriptCache
import com.ritvyom.yashoraReelgenerator.data.remote.PriorityApiGateway
import com.ritvyom.yashoraReelgenerator.data.model.VideoScript
import com.ritvyom.yashoraReelgenerator.data.network.Content
import com.ritvyom.yashoraReelgenerator.data.network.GeminiApiClient
import com.ritvyom.yashoraReelgenerator.data.network.GeminiRequest
import com.ritvyom.yashoraReelgenerator.data.network.GenerationConfig
import com.ritvyom.yashoraReelgenerator.data.network.Part
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.Locale
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

class ScriptRepository(
    private val context: Context,
    private val scriptDao: ScriptDao,
    private val preferencesManager: PreferencesManager,
    private val geminiService: com.ritvyom.yashoraReelgenerator.data.remote.GeminiService
) {

    private val localStorageCache = LocalStorageScriptCache(context)

    private val MODERN_MODELS = listOf(
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite"
    )

    private val FIREBASE_MODELS = listOf(
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite"
    )

    private fun isGenericOrFallbackScript(text: String): Boolean {
        if (text.isBlank()) return true
        val genericMarkers = listOf(
            "The secret to mastering this topic is simpler than most people think",
            "हम सभी जानते हैं कि",
            "Hum sabhi jaante hain ki",
            "बुनियादी बातों को नजरअंदाज",
            "buniyaadi baaton",
            "सफलता की असली कुंजी है",
            "इंटरनेट पर सबसे ज्यादा चर्चा क्यों हो रही है",
            "सनातन धर्म में मिलने पर दो बार",
            "Deep spiritual logic jaan kar aap hairan",
            "Sanatan dharama mein 108 ko poori mala",
            "ke peeche ka sabse bada secret",
            "Did you know that mastering",
            "मुख्य पहलुओं को अगर गहराई से समझा जाए",
            "सबसे जरूरी बात क्या है जो अक्सर लोग नजरअंदाज कर देते हैं"
        )
        return genericMarkers.any { text.contains(it, ignoreCase = true) }
    }

    private suspend fun getCleanApiKey(customKey: String): String {
        val cleanedCustom = customKey.trim().removeSurrounding("\"").removeSurrounding("'")
        if (isApiKeyValid(cleanedCustom)) return cleanedCustom
        val savedKey = try {
            preferencesManager.geminiApiKeyFlow.first().trim().removeSurrounding("\"").removeSurrounding("'")
        } catch (e: Exception) {
            ""
        }
        if (isApiKeyValid(savedKey)) return savedKey
        val buildKey = try {
            BuildConfig.GEMINI_API_KEY.trim().removeSurrounding("\"").removeSurrounding("'")
        } catch (e: Exception) {
            ""
        }
        if (isApiKeyValid(buildKey)) return buildKey
        // Tier 3 uses Firebase.ai (Firebase AI Logic) directly — never use google-services.json key for REST
        return ""
    }

    private fun isApiKeyValid(key: String): Boolean {
        val cleaned = key.trim().removeSurrounding("\"").removeSurrounding("'")
        if (cleaned.length < 16) return false
        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower.startsWith("your_") || lower.startsWith("my_") || 
            lower.contains("placeholder") || lower.contains("api_key") ||
            lower.contains("example") || lower.contains("default") ||
            lower.startsWith("<") || lower.endsWith(">") ||
            cleaned.contains(" ") || cleaned.contains("\n") || cleaned.contains("\t") ||
            cleaned == "AIzaSyBgk8mDdx3_hiPvs0MNEGQOj_5Ly29LBMA"
        ) {
            return false
        }
        return true
    }

    val allScripts: Flow<List<VideoScript>> = scriptDao.getAllScripts()

    val scriptLanguage: Flow<String> = preferencesManager.scriptLanguageFlow
    val scriptPlatform: Flow<String> = preferencesManager.scriptPlatformFlow
    val scriptDuration: Flow<String> = preferencesManager.scriptDurationFlow
    val scriptTone: Flow<String> = preferencesManager.scriptToneFlow

    suspend fun saveScriptLanguage(language: String) = preferencesManager.saveScriptLanguage(language)
    suspend fun saveScriptPlatform(platform: String) = preferencesManager.saveScriptPlatform(platform)
    suspend fun saveScriptDuration(duration: String) = preferencesManager.saveScriptDuration(duration)
    suspend fun saveScriptTone(tone: String) = preferencesManager.saveScriptTone(tone)

    fun getScriptById(id: Int): Flow<VideoScript?> = scriptDao.getScriptById(id)

    suspend fun insertScript(script: VideoScript): Long = scriptDao.insertScript(script)

    suspend fun deleteScript(script: VideoScript) = scriptDao.deleteScript(script)

    suspend fun deleteScriptById(id: Int) = scriptDao.deleteScriptById(id)

    suspend fun updateFavoriteStatus(id: Int, isFavorite: Boolean) = 
        scriptDao.updateFavoriteStatus(id, isFavorite)

    suspend fun generateVideoScript(
        topic: String,
        duration: String,
        tone: String,
        language: String,
        platform: String,
        bypassCache: Boolean = false
    ): Result<GeneratedScriptResult> {
        val customKey = try {
            preferencesManager.geminiApiKeyFlow.first()
        } catch (e: Exception) {
            ""
        }

        // Normalize topic to english standard key to enable semantic, language-agnostic caching
        val normalizedTopic = if (bypassCache) {
            topic.trim().lowercase()
        } else {
            try {
                withTimeoutOrNull(4500L) {
                    geminiService.normalizeTopicToEnglish(topic, customKey)
                } ?: topic.trim().lowercase()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ScriptRepository", "Failed to normalize topic to English, using original topic", e)
                topic.trim().lowercase()
            }
        }

        Log.i("ScriptRepository", "Original topic: '$topic' -> Normalized topic: '$normalizedTopic'")

        if (!bypassCache) {
            // 0a. Try localStorage (SharedPreferences) cache first using normalized topic
            try {
                val cachedLocalStorageScript = localStorageCache.getCachedScript(
                    topic = normalizedTopic,
                    tone = tone,
                    language = language,
                    duration = duration
                ) ?: localStorageCache.getCachedScript(
                    topic = topic,
                    tone = tone,
                    language = language,
                    duration = duration
                )
                if (cachedLocalStorageScript != null) {
                    val isGeneric = isGenericOrFallbackScript(cachedLocalStorageScript)
                    if (!isGeneric) {
                        Log.i("ScriptRepository", "localStorage Cache HIT for topic '$normalizedTopic'. Validating semantically...")
                        val parsedResult = parseScriptOutput(cachedLocalStorageScript, topic)
                        val isValid = geminiService.shouldReuseCachedScript(
                            userTopic = topic,
                            userTone = tone,
                            userLanguage = language,
                            userDuration = duration,
                            cachedTone = tone,
                            cachedLanguage = language,
                            cachedDuration = duration,
                            cachedTitle = parsedResult.title,
                            cachedScriptContent = parsedResult.fullScript,
                            customGeminiKey = customKey
                        )
                        if (isValid) {
                            Log.i("ScriptRepository", "localStorage Cache VALIDATED for topic '$topic'")
                            return Result.success(parsedResult)
                        } else {
                            Log.i("ScriptRepository", "localStorage Cache INVALIDATED semantically for topic '$topic'. Bypassing.")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("ScriptRepository", "Failed to retrieve cached script from localStorage", e)
            }

            // 0b. Try local Room database cache next (offline support & duplicate prevention) using normalized topic
            try {
                val cachedLocalScript = scriptDao.getScriptByParams(
                    topic = normalizedTopic,
                    tone = tone,
                    language = language,
                    duration = duration
                ) ?: scriptDao.getScriptByParams(
                    topic = topic,
                    tone = tone,
                    language = language,
                    duration = duration
                ) ?: scriptDao.getScriptByTopicAndLanguage(normalizedTopic, language)
                  ?: scriptDao.getScriptByTopicAndLanguage(topic, language)

                if (cachedLocalScript != null) {
                    val isGeneric = isGenericOrFallbackScript(cachedLocalScript.fullScript)
                    if (!isGeneric) {
                        Log.i("ScriptRepository", "Local Room Cache HIT for topic '$normalizedTopic'. Validating semantically...")
                        val isValid = geminiService.shouldReuseCachedScript(
                            userTopic = topic,
                            userTone = tone,
                            userLanguage = language,
                            userDuration = duration,
                            cachedTone = cachedLocalScript.tone,
                            cachedLanguage = cachedLocalScript.language,
                            cachedDuration = cachedLocalScript.duration,
                            cachedTitle = cachedLocalScript.title,
                            cachedScriptContent = cachedLocalScript.fullScript,
                            customGeminiKey = customKey
                        )
                        if (isValid) {
                            Log.i("ScriptRepository", "Local Room Cache VALIDATED for topic '$topic'")
                            // Populate localStorage as well for faster subsequent access
                            try {
                                localStorageCache.saveCachedScript(normalizedTopic, tone, language, duration, cachedLocalScript.fullScript)
                            } catch (ignore: Exception) {}

                            return Result.success(
                                GeneratedScriptResult(
                                    title = cachedLocalScript.title,
                                    fullScript = cachedLocalScript.fullScript
                                )
                            )
                        } else {
                            Log.i("ScriptRepository", "Local Room Cache INVALIDATED semantically for topic '$topic'. Bypassing.")
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("ScriptRepository", "Failed to retrieve cached script from local Room db", e)
            }

            // 1. Try to fetch from Firestore Cloud Script Cache using normalized topic
            try {
                val cachedCloudScriptResult = com.ritvyom.yashoraReelgenerator.data.remote.FirebaseCloudManager.getCachedScript(
                    topicDescription = normalizedTopic,
                    style = tone,
                    language = language,
                    durationOption = duration
                ) ?: com.ritvyom.yashoraReelgenerator.data.remote.FirebaseCloudManager.getCachedScript(
                    topicDescription = topic,
                    style = tone,
                    language = language,
                    durationOption = duration
                )
                if (cachedCloudScriptResult != null) {
                    Log.i("ScriptRepository", "Cloud Script Cache HIT for topic '$normalizedTopic'. Validating semantically...")
                    val parsedResult = parseScriptOutput(cachedCloudScriptResult.scriptText, topic)
                    val isValid = geminiService.shouldReuseCachedScript(
                        userTopic = topic,
                        userTone = tone,
                        userLanguage = language,
                        userDuration = duration,
                        cachedTone = cachedCloudScriptResult.style,
                        cachedLanguage = cachedCloudScriptResult.language,
                        cachedDuration = cachedCloudScriptResult.duration,
                        cachedTitle = parsedResult.title,
                        cachedScriptContent = parsedResult.fullScript,
                        customGeminiKey = customKey
                    )
                    if (isValid) {
                        Log.i("ScriptRepository", "Cloud Script Cache VALIDATED for topic '$topic'")
                        // Cache it locally too under both keys
                        try {
                            localStorageCache.saveCachedScript(normalizedTopic, tone, language, duration, cachedCloudScriptResult.scriptText)
                            localStorageCache.saveCachedScript(topic, tone, language, duration, cachedCloudScriptResult.scriptText)
                        } catch (ignore: Exception) {}

                        return Result.success(parsedResult)
                    } else {
                        Log.i("ScriptRepository", "Cloud Script Cache INVALIDATED semantically for topic '$topic'. Bypassing.")
                    }
                }
            } catch (e: Exception) {
                Log.w("ScriptRepository", "Failed to retrieve cached script from cloud", e)
            }
        }

        val prompt = buildPrompt(topic, duration, tone, language, platform)
        var fullText = ""
        var lastException: Throwable? = null

        val apiKey = getCleanApiKey(customKey)
        val systemInstructionText = "You are an expert video scriptwriter. Your job is to generate highly engaging, production-ready spoken scripts (narration and speech text only) without any visual or audio cue annotations, scene markings, or technical instructions. Standardize formatting with clean headers (Hook, Script Body, Outro) so it is extremely readable and ready for direct voice recording."

        val app = com.ritvyom.yashoraReelgenerator.YashoraApplication.getInstance()
        val router = app?.unifiedAiRouter

        // Unified 3-Tier Cascade:
        // Tier 1: User BYOK keys (PreferencesManager / SecureAiCredentialStore)
        // Tier 2: App built-in .env keys (Groq / Gemini)
        // Tier 3: Firebase AI Logic (Google AI Developer Backend -> Vertex AI global / us-central1)
        if (router != null) {
            try {
                Log.i("ScriptRepository", "Executing 3-Tier AI cascade via UnifiedAiRouter (User BYOK -> App .env -> Firebase AI Logic)...")
                val req = com.ritvyom.yashoraReelgenerator.data.ai.AiGenerationRequest(
                    prompt = prompt,
                    systemInstruction = systemInstructionText,
                    capability = com.ritvyom.yashoraReelgenerator.data.ai.AiCapability.SCRIPT_GENERATION
                )
                val result = router.executeWithFallback(req, allowUnifiedApiFailover = true)
                if (result.text.isNotBlank() && !isGenericOrFallbackScript(result.text)) {
                    fullText = result.text
                    Log.i("ScriptRepository", "AI generation (${result.providerUsed} - ${result.modelUsed}, fallback=${result.isFallbackUsed}) succeeded!")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (ex: Exception) {
                lastException = ex
                Log.e("ScriptRepository", "UnifiedAiRouter 3-tier cascade failed: ${ex.message}", ex)
            }
        } else {
            try {
                val generated = com.ritvyom.yashoraReelgenerator.data.remote.UnifiedApiClient.generateContent(
                    prompt = prompt,
                    systemInstruction = systemInstructionText,
                    customApiKey = apiKey
                )
                if (generated.isNotBlank() && !isGenericOrFallbackScript(generated)) {
                    fullText = generated
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                Log.e("ScriptRepository", "UnifiedApiClient generateContent failed: ${e.message}", e)
            }
        }

        if (fullText.isBlank() || isGenericOrFallbackScript(fullText)) {
            val rootCause = lastException?.message ?: "All AI tiers (User key, App .env keys, and Firebase AI Logic) failed."
            Log.e("ScriptRepository", "All 3 AI tiers exhausted without generating a script. Cause: $rootCause")
            val failureError = Exception("Unable to generate the script right now across configured AI tiers. Details: $rootCause", lastException)
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.recordNonFatal(
                "ScriptGeneration",
                lastException ?: failureError,
                mapOf("language" to language, "platform" to platform, "duration" to duration)
            )
            return Result.failure(failureError)
        }

        val parsedResultBeforeCleaning = parseScriptOutput(fullText, topic)
        val cleanedFullText = geminiService.cleanScriptText(fullText)
        val finalFullScript = cleanedFullText.ifEmpty { fullText }

        // Save successfully generated script to local caches
        try {
            localStorageCache.saveCachedScript(normalizedTopic, tone, language, duration, finalFullScript)
            localStorageCache.saveCachedScript(topic, tone, language, duration, finalFullScript)
        } catch (e: Exception) {
            Log.w("ScriptRepository", "Failed to save generated script to localStorage cache", e)
        }

        try {
            val newScript = VideoScript(
                topic = normalizedTopic,
                duration = duration,
                tone = tone,
                language = language,
                platform = platform,
                title = parsedResultBeforeCleaning.title,
                fullScript = finalFullScript
            )
            scriptDao.insertScript(newScript)
            Log.i("ScriptRepository", "Successfully saved generated script to local Room db under '$normalizedTopic'")
        } catch (e: Exception) {
            Log.w("ScriptRepository", "Failed to save script to local Room db", e)
        }

        return Result.success(GeneratedScriptResult(title = parsedResultBeforeCleaning.title, fullScript = finalFullScript))
    }

    private fun buildPrompt(
        topic: String,
        duration: String,
        tone: String,
        language: String,
        platform: String
    ): String {
        val durationDesc = when (duration.lowercase(Locale.ROOT)) {
            "short" -> "Short Reels/Shorts format (TARGET: exactly 110 to 140 words, fast-paced, high retention, 1 sentence Hook, 2 concise paragraphs of Body, 1 sentence Outro)"
            "medium" -> "Medium video format (TARGET: exactly 350 to 450 words, balanced explanatory pacing, 2-3 sentence Hook, 4-5 well-structured paragraphs of Body, 2-3 sentences Outro & CTA)"
            "long" -> "Long-form/Deep-dive format (TARGET: exactly 900 to 1200 words, comprehensive explanation with details, 4-5 sentence Hook, at least 10 detailed paragraphs of Body explaining concepts thoroughly, 3-4 sentences Outro & CTA)"
            else -> "Format matching $duration"
        }

        val toneDesc = when (tone.lowercase(Locale.ROOT)) {
            "professional" -> "Professional: Formal, structured, precise, authoritative, and business-oriented tone."
            "casual" -> "Casual: Conversational, easygoing, friendly, informal, and relaxed tone."
            "energetic" -> "Energetic: High energy, passionate, fast-paced, highly motivating, and enthusiastic tone."
            "educational" -> "Educational/Informative: Clear explanations, educational facts, engaging delivery."
            "entertaining" -> "Entertaining/Fun: High energy, funny jokes, interactive gestures, relatable style."
            "tech" -> "Tech Explainer: Fact-focused, geeky but clear, simple analogies for complex engineering."
            "dramatic" -> "Dramatic/Storytelling: Suspenseful, storytelling framework, emotional hooks, dramatic pauses."
            "comedy" -> "Humorous/Comedy: Lighthearted, jokes, fun style, extremely casual."
            else -> tone
        }

        val cleanLang = language.trim().lowercase(Locale.ROOT)
        val langInstructions = when {
            cleanLang.contains("hinglish") -> "Write in Hinglish (Conversational Hindi spoken dialogue written in Latin English alphabet A-Z)."
            cleanLang.contains("hindi") -> "Write 100% in pure, natural Hindi using ONLY standard Devanagari script (हिंदी). STRICTLY FORBIDDEN to use Romanized Hinglish or English Latin letters (A-Z) in any spoken sentence—even borrowed words like video, AI, phone, share, like, subscribe MUST be written in Devanagari (वीडियो, एआई, फोन, शेयर, लाइक, सब्सक्राइब)."
            cleanLang.contains("urdu") -> "Write entirely in natural, engaging Urdu using standard Urdu script (اردو). Use authentic Pakistani / South Asian viral creator vocabulary."
            cleanLang.contains("spanish") || cleanLang.contains("español") -> "Write entirely in modern, engaging Spanish (Español) using standard Spanish grammar, suitable for international and Latin American audiences."
            cleanLang.contains("arabic") || cleanLang.contains("العربية") -> "Write entirely in clear, engaging Modern Standard Arabic (العربية) with natural flow for short-form video narration."
            cleanLang.contains("french") || cleanLang.contains("français") -> "Write entirely in natural, engaging French (Français) with modern conversational rhythm."
            cleanLang.contains("german") || cleanLang.contains("deutsch") -> "Write entirely in natural, engaging German (Deutsch) with clear pacing and professional or casual tone."
            cleanLang.contains("chinese") || cleanLang.contains("中文") -> "Write entirely in natural, viral short-form Chinese (Mandarin / 中文) using standard characters."
            cleanLang.contains("japanese") || cleanLang.contains("日本語") -> "Write entirely in natural Japanese (日本語) using Kanji, Hiragana, and Katakana."
            cleanLang.contains("korean") || cleanLang.contains("한국어") -> "Write entirely in natural, conversational Korean (한국어) using Hangul."
            cleanLang.contains("portuguese") || cleanLang.contains("português") -> "Write entirely in natural, energetic Portuguese (Português, Brasil/Portugal)."
            cleanLang.contains("russian") || cleanLang.contains("русский") -> "Write entirely in engaging Russian (Русский) with Cyrillic script."
            cleanLang.contains("indonesian") || cleanLang.contains("bahasa") -> "Write entirely in engaging Indonesian (Bahasa Indonesia) popular with TikTok and Reels creators."
            cleanLang.contains("turkish") || cleanLang.contains("türkçe") -> "Write entirely in natural Turkish (Türkçe)."
            cleanLang.contains("bengali") || cleanLang.contains("বাংলা") -> "Write entirely in natural Bengali (বাংলা) script."
            cleanLang.contains("marathi") || cleanLang.contains("मराठी") -> "Write entirely in natural Marathi (मराठी) script."
            cleanLang.contains("telugu") || cleanLang.contains("తెలుగు") -> "Write entirely in natural Telugu (తెలుగు) script."
            cleanLang.contains("tamil") || cleanLang.contains("தமிழ்") -> "Write entirely in natural Tamil (தமிழ்) script."
            cleanLang.contains("gujarati") || cleanLang.contains("ગુજરાતી") -> "Write entirely in natural Gujarati (ગુજરાતી) script."
            cleanLang.contains("punjabi") || cleanLang.contains("ਪੰਜਾਬੀ") -> "Write entirely in natural Punjabi (ਪੰਜਾਬੀ / Gurmukhi) script."
            cleanLang.contains("english") -> "Write entirely in high-retention English (standard conversational, viral hook, concise speech)."
            else -> "Write entirely in the user's requested language: '$language' in its native written script with authentic, engaging spoken vocabulary."
        }

        return """
            Write a complete, highly engaging video script on the topic: "$topic"
            
            Platform: $platform
            Target Length & Format Constraints: $durationDesc
            Tone/Style: $toneDesc
            Language Rules: $langInstructions

            CRITICAL VALUE PROPOSITION:
            - The script MUST contain ONLY the actual spoken script text (narration, speech, voiceover, dialogue, host talk) that the creator will read in front of the camera or record as a voiceover.
            
            STRICT RULES - NO TECHNICAL SUGGESTIONS OR SCENES:
            - DO NOT include any Scene markings (e.g. NO [Scene 1], [Scene 2], etc.).
            - DO NOT suggest any Visual cues, camera angles, or on-screen text overlays (e.g. NO "Visuals (दृश्य)", NO "Camera moves", etc.).
            - DO NOT suggest any Audio cues, sound effects, or background music adjustments (e.g. NO "Audio (संगीत)", NO "SFX", etc.).
            - DO NOT include any technical instructions, director suggestions, or editor notes.
            - Just write the raw spoken script content flow directly as continuous paragraphs or readable bullet points, organized logically with simple markdown headings (such as Hook, SCRIPT BODY, Outro).

            CRITICAL COMPLETION REQUIREMENT (NEVER CUT OFF):
            - The script MUST have a complete, cohesive, and satisfying ending. 
            - It MUST NOT end abruptly, freeze in the middle, or cut off mid-sentence.
            - Ensure that you plan your writing so the entire topic is perfectly covered and brought to a natural conclusion within the specified target length limit.
            - The final line under OUTRO & CTA must be a fully complete and rounded closing sentence.

            Please format the output in Markdown EXACTLY as follows:

            # TITLE: [Catchy click-worthy video title]

            ## HOOK
            [Enter the spoken opening lines that will grab user attention immediately. Make it extremely conversational and direct.]

            ## SCRIPT BODY
            [Enter the main body of the spoken script. This should be a direct, continuous stream of spoken paragraphs or lines that the host speaks. Do not add any scenes, visual instructions or cue tags here. Just write the spoken script directly, flowing naturally from point to point.]

            ## OUTRO & CTA
            [Enter the spoken closing remarks and a call to action (like, subscribe, comment).]

            Ensure all text is written out in full conversational sentences so the user can read them directly to record their video. Keep the tone natural, energetic, and friendly! Do not add any extra meta-explanations like "Sure, here is your script" or "Let me know if you need changes." Start directly with the title.
        """.trimIndent()
    }

    private fun parseScriptOutput(fullText: String, topic: String): GeneratedScriptResult {
        val lines = fullText.lines()
        var title = ""
        for (line in lines) {
            val clean = line.trim()
            if (clean.startsWith("# TITLE:", ignoreCase = true)) {
                title = clean.removePrefix("# TITLE:").removePrefix("# Title:").trim()
                break
            } else if (clean.startsWith("# Title:", ignoreCase = true)) {
                title = clean.removePrefix("# Title:").trim()
                break
            } else if (clean.startsWith("Title:", ignoreCase = true)) {
                title = clean.removePrefix("Title:").trim()
                break
            } else if (clean.startsWith("# ")) {
                title = clean.removePrefix("# ").trim()
                break
            }
        }

        if (title.isEmpty()) {
            title = "Video Script: $topic"
        }

        return GeneratedScriptResult(
            title = title,
            fullScript = fullText
        )
    }
}

data class GeneratedScriptResult(
    val title: String,
    val fullScript: String
)
