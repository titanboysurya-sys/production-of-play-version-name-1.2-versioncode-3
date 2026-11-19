package com.ritvyom.yashoraReelgenerator.data.ai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Adapter for Groq (Ultra-fast LLM inference, OpenAI-compatible API).
 *
 * Implements dynamic real-time model discovery and multi-model failover:
 * 1. Discovers currently active models from Groq API (/openai/v1/models) for the specific key.
 * 2. Filters out decommissioned, audio (whisper), and guard/moderation models.
 * 3. Tries candidate models sequentially; if any model returns 404 (model_not_found)
 *    or 400 (model_decommissioned), it seamlessly falls over to the next active model.
 */
class GroqProviderAdapter(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) : AiProviderAdapter {

    companion object {
        private const val TAG = "GroqAdapter"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        // Verified active generative Chat models on Groq Developer Free Tier
        // (Decommissioned models like llama3, llama-3.1, llama-3.3, gemma2, and guard-only models removed)
        private val FALLBACK_MODELS = listOf(
            "openai/gpt-oss-120b",
            "qwen/qwen3.8-27b",
            "openai/gpt-oss-20b",
            "allam-2-7b"
        )
    }

    override val providerId: ProviderId = ProviderId.GROQ

    override val supportedCapabilities: Set<AiCapability> = setOf(
        AiCapability.TEXT_GENERATION,
        AiCapability.CHAT,
        AiCapability.SCRIPT_GENERATION,
        AiCapability.TRANSLATION,
        AiCapability.REWRITING,
        AiCapability.STORY_GENERATION,
        AiCapability.PROMPT_GENERATION
    )

    override val availableModels: List<String> = FALLBACK_MODELS

    override val defaultModel: String = "openai/gpt-oss-120b"

    // Cache discovered models per API key for 5 minutes
    private val cachedActiveModels = ConcurrentHashMap<String, Pair<Long, List<String>>>()

    override suspend fun generate(
        request: AiGenerationRequest,
        apiKey: String,
        modelOverride: String?
    ): AiGenerationResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().removeSurrounding("\"").removeSurrounding("'")

        // 1. Fetch live active models for this user's specific Groq key
        val liveModels = fetchLiveActiveModels(cleanKey)

        // 2. Build candidate models queue for multi-model failover
        val modelsToTry = mutableListOf<String>()
        if (!modelOverride.isNullOrBlank() && modelOverride != "auto") {
            modelsToTry.add(modelOverride)
        }
        for (m in liveModels) {
            if (!modelsToTry.contains(m)) {
                modelsToTry.add(m)
            }
        }
        for (m in FALLBACK_MODELS) {
            if (!modelsToTry.contains(m)) {
                modelsToTry.add(m)
            }
        }

        var lastException: Exception? = null

        for ((mIdx, model) in modelsToTry.withIndex()) {
            try {
                Log.i(TAG, "Executing Groq request with model: $model (Candidate ${mIdx + 1}/${modelsToTry.size})...")
                val result = executeSingleModel(request, cleanKey, model)
                Log.i(TAG, "Groq generation succeeded with model: $model")
                return@withContext result
            } catch (e: AiProviderException) {
                lastException = e
                // If model is rate limited/quota full (429), not found (404), decommissioned (400),
                // temporarily unavailable, or server error (500/503), switch immediately to the next candidate model!
                if (e.statusCode == 429 || e.errorType == AiErrorType.RATE_LIMITED ||
                    e.statusCode == 404 || e.statusCode == 400 ||
                    e.errorType == AiErrorType.MODEL_UNAVAILABLE ||
                    (e.statusCode ?: 0) in 500..599
                ) {
                    Log.w(TAG, "Groq model $model returned HTTP ${e.statusCode} (${e.message}). Switching to next active model...")
                    continue
                }
                // If authentication error (401/403 invalid key), fail out so router can fall back to app's built-in AI
                throw e
            } catch (e: Exception) {
                lastException = e
                Log.w(TAG, "Groq model $model caught exception: ${e.message}. Attempting next model...")
                continue
            }
        }

        throw lastException ?: AiProviderException(
            AiErrorType.MODEL_UNAVAILABLE,
            "All Groq candidate models failed or were unavailable on this account",
            providerId
        )
    }

    private fun executeSingleModel(
        request: AiGenerationRequest,
        apiKey: String,
        model: String
    ): AiGenerationResult {
        val url = "https://api.groq.com/openai/v1/chat/completions"

        val rootJson = JSONObject()
        rootJson.put("model", model)
        rootJson.put("temperature", request.temperature)
        rootJson.put("max_tokens", request.maxTokens)

        val isJsonExpected = request.responseMimeType == "application/json" || request.responseJsonSchema != null
        var userPrompt = request.prompt
        val systemInstruction = request.systemInstruction

        // Groq API requirement: When response_format is {"type": "json_object"}, messages MUST contain the word 'json'
        if (isJsonExpected) {
            val containsJson = (systemInstruction?.contains("json", ignoreCase = true) == true) ||
                               userPrompt.contains("json", ignoreCase = true)
            if (!containsJson) {
                userPrompt += "\n\nRespond strictly in valid JSON format."
            }
            rootJson.put("response_format", JSONObject().put("type", "json_object"))
        }

        val messages = JSONArray()
        if (!systemInstruction.isNullOrBlank()) {
            messages.put(JSONObject().apply {
                put("role", "system")
                put("content", systemInstruction)
            })
        }
        messages.put(JSONObject().apply {
            put("role", "user")
            put("content", userPrompt)
        })
        rootJson.put("messages", messages)

        val reqBody = rootJson.toString().toRequestBody(JSON_MEDIA_TYPE)
        val httpRequest = Request.Builder()
            .url(url)
            .post(reqBody)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("User-Agent", "Yashora/2.0 (Android; BYOK)")
            .build()

        val (code, isSuccessful, bodyString) = httpClient.newCall(httpRequest).execute().use { resp ->
            Triple(resp.code, resp.isSuccessful, resp.body?.string() ?: "")
        }

        if (!isSuccessful) {
            val errorType = when (code) {
                401, 403 -> AiErrorType.INVALID_API_KEY
                429 -> AiErrorType.RATE_LIMITED
                404 -> AiErrorType.MODEL_UNAVAILABLE
                in 500..599 -> AiErrorType.PROVIDER_UNAVAILABLE
                else -> AiErrorType.COMPATIBLE_API_FAILURE
            }

            var serverMsg = ""
            var errorCode = ""
            try {
                val errJson = JSONObject(bodyString)
                val errObj = errJson.optJSONObject("error")
                serverMsg = errObj?.optString("message", "") ?: errJson.optString("error", "")
                errorCode = errObj?.optString("code", "") ?: ""
            } catch (_: Exception) {}

            val detail = if (serverMsg.isNotBlank()) "Groq API HTTP $code ($model): $serverMsg" else "Groq API error HTTP $code ($model)"
            Log.w(TAG, "Groq call failed [$model]: HTTP $code, code=$errorCode, msg=$serverMsg")
            throw AiProviderException(errorType, detail, providerId, code)
        }

        val json = JSONObject(bodyString)
        val choices = json.optJSONArray("choices")
        val firstChoice = choices?.optJSONObject(0)
        val message = firstChoice?.optJSONObject("message")
        val content = message?.optString("content", "") ?: ""

        var cleanContent = content.trim()
        if (isJsonExpected && cleanContent.startsWith("```")) {
            val lines = cleanContent.lines()
            if (lines.size >= 2) {
                cleanContent = lines.subList(1, lines.size - 1).joinToString("\n").trim()
            }
        }

        return AiGenerationResult(
            text = cleanContent,
            providerUsed = providerId,
            modelUsed = model,
            rawResponse = bodyString
        )
    }

    /**
     * Dynamically queries Groq /openai/v1/models to fetch real-time active models for this key.
     */
    private fun fetchLiveActiveModels(apiKey: String): List<String> {
        val cacheEntry = cachedActiveModels[apiKey]
        if (cacheEntry != null && System.currentTimeMillis() - cacheEntry.first < 300_000L && cacheEntry.second.isNotEmpty()) {
            return cacheEntry.second
        }

        try {
            val req = Request.Builder()
                .url("https://api.groq.com/openai/v1/models")
                .get()
                .header("Authorization", "Bearer $apiKey")
                .header("User-Agent", "Yashora/2.0 (Android; BYOK)")
                .build()

            val (respCode, isSuccessful, body) = httpClient.newCall(req).execute().use { resp ->
                Triple(resp.code, resp.isSuccessful, resp.body?.string() ?: "")
            }
            if (isSuccessful) {
                val json = JSONObject(body)
                val data = json.optJSONArray("data")
                if (data != null && data.length() > 0) {
                    val rawModels = mutableListOf<String>()
                    for (i in 0 until data.length()) {
                        val obj = data.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "")
                        val active = obj.optBoolean("active", true)
                        if (id.isNotBlank() && active) {
                            rawModels.add(id)
                        }
                    }

                    // Filter out audio whisper, guard/safeguard, embedding, or decommissioned models
                    val chatModels = rawModels.filter { id ->
                        val lower = id.lowercase()
                        !lower.contains("whisper") &&
                        !lower.contains("guard") &&
                        !lower.contains("safeguard") &&
                        !lower.contains("embed") &&
                        !lower.contains("gemma2") &&
                        !lower.contains("llama3") &&
                        !lower.contains("llama-3.1") &&
                        !lower.contains("llama-3.3")
                    }

                    // Sort models by capability rank
                    val sortedModels = chatModels.sortedWith { a, b ->
                        getModelPreferenceRank(a).compareTo(getModelPreferenceRank(b))
                    }

                    if (sortedModels.isNotEmpty()) {
                        Log.i(TAG, "Discovered ${sortedModels.size} live active Groq models: $sortedModels")
                        cachedActiveModels[apiKey] = System.currentTimeMillis() to sortedModels
                        return sortedModels
                    }
                }
            } else {
                Log.w(TAG, "Failed to query live Groq models, HTTP $respCode")
                if (respCode == 401 || respCode == 403) {
                    throw AiProviderException(
                        AiErrorType.INVALID_API_KEY,
                        "Groq API key unauthorized (HTTP $respCode)",
                        providerId,
                        respCode
                    )
                }
            }
        } catch (e: AiProviderException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Exception querying live Groq models: ${e.message}")
        }

        return FALLBACK_MODELS
    }

    private fun getModelPreferenceRank(id: String): Int {
        val l = id.lowercase()
        return when {
            l.contains("gpt-oss-120b") -> 1
            l.contains("qwen3.8-27b") -> 2
            l.contains("qwen") -> 3
            l.contains("gpt-oss-20b") -> 4
            l.contains("allam-2-7b") -> 5
            l.contains("allam") -> 6
            else -> 99
        }
    }

    override suspend fun testConnection(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().removeSurrounding("\"").removeSurrounding("'")
        try {
            val request = Request.Builder()
                .url("https://api.groq.com/openai/v1/models")
                .get()
                .header("Authorization", "Bearer $cleanKey")
                .header("User-Agent", "Yashora/2.0 (Android; BYOK-Test)")
                .build()

            val (code, isSuccessful) = httpClient.newCall(request).execute().use { resp ->
                resp.code to resp.isSuccessful
            }
            if (isSuccessful) {
                val liveModels = try { fetchLiveActiveModels(cleanKey) } catch (_: Exception) { FALLBACK_MODELS }
                val modelCount = liveModels.size
                Result.success("Connection Successful ($modelCount models active on Groq)")
            } else {
                val msg = if (code == 401) "Invalid API key" else "Returned HTTP $code"
                Result.failure(AiProviderException(AiErrorType.AUTHENTICATION_ERROR, msg, providerId, code))
            }
        } catch (e: Exception) {
            Result.failure(AiProviderException(AiErrorType.NETWORK_ERROR, "Network error: ${e.localizedMessage}", providerId, cause = e))
        }
    }
}
