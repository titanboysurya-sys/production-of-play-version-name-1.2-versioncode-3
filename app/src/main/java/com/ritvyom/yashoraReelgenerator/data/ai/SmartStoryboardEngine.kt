package com.ritvyom.yashoraReelgenerator.data.ai

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.content as aiContent
import com.google.firebase.ai.type.generationConfig as aiGenerationConfig
import com.ritvyom.yashoraReelgenerator.BuildConfig
import com.ritvyom.yashoraReelgenerator.domain.models.SmartStoryboard
import com.ritvyom.yashoraReelgenerator.domain.models.SmartStoryboardScene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Intelligent Storyboard Engine utilizing the Gemini API (Firebase AI Logic / REST).
 * Automatically breaks narrative prompts into distinct, timed scenes with cinematic visual descriptions.
 */
class SmartStoryboardEngine(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {

    companion object {
        private const val TAG = "SmartStoryboardEngine"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val PREFERRED_MODELS = listOf(
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite"
        )
    }

    suspend fun generateStoryboard(
        prompt: String,
        targetDurationSec: Int = 30,
        style: String = "Cinematic 4K",
        language: String = "English",
        pacing: String = "Dynamic",
        customApiKey: String = ""
    ): Result<SmartStoryboard> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Narrative prompt cannot be empty"))
        }

        val estimatedSceneCount = (targetDurationSec / 5).coerceIn(3, 14)

        val systemInstruction = """
            You are an elite Hollywood Storyboard Director and AI Visual Cinematographer.
            Your task is to take a user's story concept or narrative prompt and automatically divide it into a sequence of distinct, precisely timed scenes with suggested visual content descriptions for each scene.
            
            Key Rules:
            1. Total runtime MUST closely match $targetDurationSec seconds (generate exactly $estimatedSceneCount distinct sequential scenes).
            2. Each scene must have an exact integer duration in seconds (between 3 and 7 seconds each).
            3. "narrationText" is the spoken voiceover line in $language. Keep it rhythmic, impactful, and punchy.
            4. "visualDescription" MUST be a vivid, 3-4 sentence cinematic English description detailing:
               - The main subject/character, action, and expression.
               - Camera movement and shot composition (e.g. wide drone sweep, low-angle tracking, macro detail).
               - Atmosphere, lighting, depth-of-field, color grading, matching the "$style" visual aesthetic.
            5. "suggestedKeywords" must be 2 to 4 clean English search terms for stock footage engines (e.g. "tokyo neon rain", "astronaut helmet reflection").
            6. "cameraMovement" must specify the exact lens technique (e.g., Drone Aerial Shot, Low Angle Tracking, Macro Close-Up, Dolly Zoom, Rapid Whip Pan).
            7. "mood" describes the emotional tone of the scene beat (e.g., Mysterious, Euphoric, Intense, Inspiring).
            8. Output MUST be valid pure JSON matching the requested schema.
        """.trimIndent()

        val userMessage = """
            Create a complete Smart Storyboard for the following narrative:
            
            STORY PROMPT / NARRATIVE:
            $cleanPrompt
            
            PARAMETERS:
            - Target Duration: $targetDurationSec seconds
            - Visual Aesthetic Style: $style
            - Narration Language: $language
            - Video Pacing: $pacing
            - Required Scene Count: approximately $estimatedSceneCount scenes
            
            Format response strictly as a JSON object with this exact structure:
            {
              "title": "A short captivating title for the story",
              "concept": "1-2 sentence core premise summary",
              "scenes": [
                {
                  "sceneNumber": 1,
                  "durationSeconds": 5,
                  "narrationText": "Voiceover words spoken in $language",
                  "visualDescription": "Vivid 3-4 sentence cinematic English prompt describing characters, camera framing, lighting, and action",
                  "suggestedKeywords": "specific stock search keywords",
                  "cameraMovement": "Specific camera movement",
                  "mood": "Scene emotional beat",
                  "soundFxCue": "Sound effect cue"
                }
              ]
            }
        """.trimIndent()

        // 1. Unified Multi-Tier Router (Tier 1: User BYOK -> Tier 2: App .env keys -> Tier 3: Enterprise Vertex AI)
        val appInstance = com.ritvyom.yashoraReelgenerator.YashoraApplication.getInstance()
        val router = appInstance?.unifiedAiRouter
        var routerAttempted = false
        if (router != null) {
            routerAttempted = true
            try {
                val req = AiGenerationRequest(
                    prompt = userMessage,
                    systemInstruction = systemInstruction,
                    capability = AiCapability.STORY_GENERATION,
                    responseMimeType = "application/json"
                )
                val genResult = router.executeWithFallback(req, allowUnifiedApiFailover = true)
                val parsed = parseStoryboardJson(genResult.text, cleanPrompt, targetDurationSec, style, language, pacing)
                if (parsed != null && parsed.scenes.isNotEmpty()) {
                    Log.d(TAG, "Successfully generated Smart Storyboard via UnifiedAiRouter (${genResult.providerUsed} - ${genResult.modelUsed})")
                    return@withContext Result.success(parsed.recalculateTimestamps())
                }
            } catch (e: Exception) {
                Log.w(TAG, "UnifiedAiRouter storyboard generation encountered: ${e.message}")
            }
        }

        // Only run direct REST / Firebase AI fallback when UnifiedAiRouter is unavailable or an explicit custom key override was provided
        if (!routerAttempted || customApiKey.isNotBlank()) {
            // 2. Try REST Gemini API with resolved API Key BEFORE Firebase AI
            val resolvedApiKey = resolveApiKey(customApiKey)
            if (resolvedApiKey.isNotEmpty()) {
                val restResult = tryRestGeminiGeneration(resolvedApiKey, systemInstruction, userMessage)
                if (restResult != null) {
                    val parsed = parseStoryboardJson(restResult, cleanPrompt, targetDurationSec, style, language, pacing)
                    if (parsed != null && parsed.scenes.isNotEmpty()) {
                        Log.d(TAG, "Successfully generated Smart Storyboard via Gemini REST API (${parsed.scenes.size} scenes)")
                        return@withContext Result.success(parsed.recalculateTimestamps())
                    }
                }
            }

            // 3. Try direct Firebase AI Logic SDK (GoogleAI Developer API -> VertexAI) as fallback
            if (!routerAttempted) {
                val firebaseResult = tryFirebaseAiGeneration(systemInstruction, userMessage)
                if (firebaseResult != null) {
                    val parsed = parseStoryboardJson(firebaseResult, cleanPrompt, targetDurationSec, style, language, pacing)
                    if (parsed != null && parsed.scenes.isNotEmpty()) {
                        Log.d(TAG, "Successfully generated Smart Storyboard via Firebase AI Logic SDK (${parsed.scenes.size} scenes)")
                        return@withContext Result.success(parsed.recalculateTimestamps())
                    }
                }
            }
        }

        // 4. Intelligent fallback generator (never leaves user stuck)
        Log.w(TAG, "External AI endpoints unavailable; utilizing intelligent local narrative scene decomposition")
        val fallbackStoryboard = createSmartLocalStoryboard(cleanPrompt, targetDurationSec, style, language, pacing)
        Result.success(fallbackStoryboard.recalculateTimestamps())
    }

    private suspend fun tryFirebaseAiGeneration(systemInstruction: String, userPrompt: String): String? {
        val backends = listOf(
            "GoogleAI" to GenerativeBackend.googleAI(),
            "VertexAI(global)" to GenerativeBackend.vertexAI(location = "global"),
            "VertexAI(us-central1)" to GenerativeBackend.vertexAI(location = "us-central1")
        )

        val orderedModels = com.ritvyom.yashoraReelgenerator.data.remote.UnifiedApiClient
            .getOrderedFirebaseModels(PREFERRED_MODELS)
        for ((backendLabel, backend) in backends) {
            for (modelName in orderedModels) {
                try {
                    val model = Firebase.ai(backend = backend).generativeModel(
                        modelName = modelName,
                        generationConfig = aiGenerationConfig {
                            responseMimeType = "application/json"
                            temperature = 0.5f
                            maxOutputTokens = 8192
                        },
                        systemInstruction = aiContent {
                            text(systemInstruction)
                        }
                    )
                    val response = withTimeout(30_000L) {
                        model.generateContent(userPrompt)
                    }
                    val content = response.text?.trim()
                    if (!content.isNullOrEmpty()) {
                        Log.i(TAG, "Firebase AI Logic succeeded [$backendLabel / $modelName]")
                        return content
                    }
                } catch (e: TimeoutCancellationException) {
                    com.ritvyom.yashoraReelgenerator.data.remote.UnifiedApiClient
                        .recordFirebaseModelTransientFailure(modelName, e)
                    Log.w(TAG, "Firebase AI timed out [$backendLabel / $modelName]; trying next fallback...")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    com.ritvyom.yashoraReelgenerator.data.remote.UnifiedApiClient
                        .recordFirebaseModelTransientFailure(modelName, e)
                    Log.e(TAG, "Firebase AI failed [$backendLabel / $modelName]: ${e.message}", e)
                }
            }
        }
        return null
    }

    private suspend fun tryRestGeminiGeneration(
        apiKey: String,
        systemInstruction: String,
        userPrompt: String
    ): String? {
        for (modelName in PREFERRED_MODELS) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"

                val rootJson = JSONObject().apply {
                    put("contents", JSONArray().apply {
                        put(JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().apply {
                                put(JSONObject().put("text", userPrompt))
                            })
                        })
                    })
                    put("systemInstruction", JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().put("text", systemInstruction))
                        })
                    })
                    put("generationConfig", JSONObject().apply {
                        put("responseMimeType", "application/json")
                        put("temperature", 0.5)
                        put("maxOutputTokens", 8192)
                    })
                }

                val request = Request.Builder()
                    .url(url)
                    .post(rootJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bodyString = response.body?.string() ?: ""
                        val json = JSONObject(bodyString)
                        val candidates = json.optJSONArray("candidates")
                        if (candidates != null && candidates.length() > 0) {
                            val candidate = candidates.getJSONObject(0)
                            val content = candidate.optJSONObject("content")
                            val parts = content?.optJSONArray("parts")
                            if (parts != null && parts.length() > 0) {
                                val text = parts.getJSONObject(0).optString("text")
                                if (text.isNotEmpty()) {
                                    return text
                                }
                            }
                        }
                    } else {
                        val code = response.code
                        Log.w(TAG, "REST Gemini call returned HTTP $code for $modelName")
                        if (code == 400 || code == 401 || code == 403 || code == 429) {
                            break
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "REST Gemini call failed for $modelName: ${e.message}")
            }
        }
        return null
    }

    private fun resolveApiKey(customKey: String): String {
        val cleanedCustom = customKey.trim().removeSurrounding("\"").removeSurrounding("'")
        if (cleanedCustom.length > 15) return cleanedCustom
        val buildKey = try {
            BuildConfig.GEMINI_API_KEY.trim().removeSurrounding("\"").removeSurrounding("'")
        } catch (_: Exception) {
            ""
        }
        if (buildKey.isNotEmpty() &&
            !buildKey.contains("your_", ignoreCase = true) &&
            !buildKey.contains("placeholder", ignoreCase = true) &&
            !buildKey.contains("api_key", ignoreCase = true) &&
            buildKey.length > 15
        ) {
            return buildKey
        }
        return ""
    }

    private fun parseStoryboardJson(
        jsonString: String,
        originalPrompt: String,
        targetDurationSec: Int,
        style: String,
        language: String,
        pacing: String
    ): SmartStoryboard? {
        try {
            val cleaned = cleanJsonString(jsonString)
            val json = JSONObject(cleaned)

            val title = json.optString("title", "Cinematic Story: " + originalPrompt.take(25))
            val concept = json.optString("concept", originalPrompt)

            val scenesArray = json.optJSONArray("scenes") ?: return null
            val sceneList = mutableListOf<SmartStoryboardScene>()

            for (i in 0 until scenesArray.length()) {
                val scObj = scenesArray.getJSONObject(i)
                val sceneNum = scObj.optInt("sceneNumber", i + 1)
                val duration = scObj.optInt("durationSeconds", 5).coerceIn(2, 15)
                val narration = scObj.optString("narrationText", "").trim()
                val visualDesc = scObj.optString("visualDescription", "").trim()
                val keywords = scObj.optString("suggestedKeywords", "").trim()
                val camera = scObj.optString("cameraMovement", "Cinematic Medium Shot").trim()
                val mood = scObj.optString("mood", "Atmospheric").trim()
                val soundFx = scObj.optString("soundFxCue", "").trim()

                if (narration.isNotEmpty() || visualDesc.isNotEmpty()) {
                    sceneList.add(
                        SmartStoryboardScene(
                            sceneNumber = sceneNum,
                            durationSeconds = duration,
                            narrationText = narration,
                            visualDescription = visualDesc.ifEmpty { "High-definition 4K visual representation of $narration" },
                            suggestedKeywords = keywords.ifEmpty { extractKeywords(narration) },
                            cameraMovement = camera,
                            mood = mood,
                            soundFxCue = soundFx
                        )
                    )
                }
            }

            if (sceneList.isNotEmpty()) {
                return SmartStoryboard(
                    title = title,
                    concept = concept,
                    targetDurationSeconds = targetDurationSec,
                    style = style,
                    language = language,
                    pacing = pacing,
                    scenes = sceneList
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing Gemini Storyboard JSON", e)
        }
        return null
    }

    private fun cleanJsonString(raw: String): String {
        var str = raw.trim()
        if (str.startsWith("```json")) {
            str = str.removePrefix("```json").trim()
        } else if (str.startsWith("```")) {
            str = str.removePrefix("```").trim()
        }
        if (str.endsWith("```")) {
            str = str.removeSuffix("```").trim()
        }
        val firstBrace = str.indexOf('{')
        val lastBrace = str.lastIndexOf('}')
        if (firstBrace != -1 && lastBrace != -1 && lastBrace > firstBrace) {
            str = str.substring(firstBrace, lastBrace + 1)
        }
        return str
    }

    private fun extractKeywords(text: String): String {
        val stopWords = setOf("the", "and", "a", "an", "in", "on", "at", "to", "for", "with", "is", "are", "this", "that")
        return text.split(Regex("\\s+"))
            .map { it.replace(Regex("[^a-zA-Z]"), "").lowercase() }
            .filter { it.length > 3 && it !in stopWords }
            .take(4)
            .joinToString(", ")
    }

    /**
     * Local intelligent narrative splitter ensuring offline reliability.
     */
    private fun createSmartLocalStoryboard(
        prompt: String,
        targetDurationSec: Int,
        style: String,
        language: String,
        pacing: String
    ): SmartStoryboard {
        val sentences = prompt.split(Regex("[.!?\n]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val targetScenesCount = (targetDurationSec / 5).coerceIn(3, 10)
        val perSceneDuration = (targetDurationSec / targetScenesCount).coerceIn(3, 8)

        val cameraAngles = listOf(
            "Low Angle Hero Shot",
            "Sweeping Drone Aerial",
            "Intense Macro Close-Up",
            "Slow Dolly Push-In",
            "Atmospheric Dutch Angle",
            "Dynamic Tracking Shot",
            "Wide Establishing Landscape"
        )

        val moods = listOf("Dramatic", "Mysterious", "Inspiring", "Intense", "Vibrant", "Reflective")

        val generatedScenes = mutableListOf<SmartStoryboardScene>()

        if (sentences.size >= targetScenesCount) {
            for (i in 0 until targetScenesCount) {
                val sentence = sentences[i]
                val camera = cameraAngles[i % cameraAngles.size]
                val mood = moods[i % moods.size]
                val kw = extractKeywords(sentence).ifEmpty { "cinematic visual, $style" }

                generatedScenes.add(
                    SmartStoryboardScene(
                        sceneNumber = i + 1,
                        durationSeconds = perSceneDuration,
                        narrationText = sentence,
                        visualDescription = "Cinematic $style visual showing: $sentence. Filmed with a $camera, capturing rich atmospheric lighting, ultra-sharp detail, and immersive perspective.",
                        suggestedKeywords = kw,
                        cameraMovement = camera,
                        mood = mood,
                        soundFxCue = if (i == 0) "Subtle cinematic boom" else "Ambient atmospheric audio"
                    )
                )
            }
        } else {
            // Narrative prompt decomposition into sequential story beats
            val beats = listOf(
                "Introduction to the premise: ${prompt.take(60)}",
                "The central journey unfolds with rising tension and stunning details.",
                "Key revelation or climax as the story peaks in significance.",
                "Compelling closing conclusion leaving a strong impression on the viewer."
            )

            val sceneCountToMake = targetScenesCount.coerceAtLeast(beats.size)
            for (i in 0 until sceneCountToMake) {
                val beat = if (i < beats.size) beats[i] else "Continuing dramatic progression of $prompt"
                val camera = cameraAngles[i % cameraAngles.size]
                val mood = moods[i % moods.size]

                generatedScenes.add(
                    SmartStoryboardScene(
                        sceneNumber = i + 1,
                        durationSeconds = perSceneDuration,
                        narrationText = beat,
                        visualDescription = "Vivid $style scene illustrating $beat. Composition features $camera, rich textures, golden hour cinematic lighting, and 4K photorealistic resolution.",
                        suggestedKeywords = extractKeywords(prompt).ifEmpty { "cinematic scene, ultra HD" },
                        cameraMovement = camera,
                        mood = mood,
                        soundFxCue = "Cinematic transition audio"
                    )
                )
            }
        }

        return SmartStoryboard(
            title = prompt.take(30).capitalize(java.util.Locale.ROOT),
            concept = prompt,
            targetDurationSeconds = targetDurationSec,
            style = style,
            language = language,
            pacing = pacing,
            scenes = generatedScenes
        )
    }
}
