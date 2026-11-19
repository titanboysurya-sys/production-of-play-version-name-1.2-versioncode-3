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
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Adapter for user-provided Anthropic Claude API (Messages API).
 */
class ClaudeProviderAdapter(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) : AiProviderAdapter {

    companion object {
        private const val TAG = "ClaudeAdapter"
        private const val BASE_URL = "https://api.anthropic.com/v1"
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    override val providerId: ProviderId = ProviderId.CLAUDE

    override val supportedCapabilities: Set<AiCapability> = setOf(
        AiCapability.TEXT_GENERATION,
        AiCapability.CHAT,
        AiCapability.SCRIPT_GENERATION,
        AiCapability.TRANSLATION,
        AiCapability.REWRITING,
        AiCapability.STORY_GENERATION,
        AiCapability.PROMPT_GENERATION
    )

    override val availableModels: List<String> = listOf(
        "claude-sonnet-4-20250514",
        "claude-3-7-sonnet-20250219",
        "claude-3-5-sonnet-20241022",
        "claude-3-5-haiku-20241022"
    )

    override val defaultModel: String = "claude-sonnet-4-20250514"

    override suspend fun generate(
        request: AiGenerationRequest,
        apiKey: String,
        modelOverride: String?
    ): AiGenerationResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().removeSurrounding("\"").removeSurrounding("'")

        val modelsToTry = mutableListOf<String>()
        if (!modelOverride.isNullOrBlank() && modelOverride != "auto") {
            modelsToTry.add(modelOverride)
        }
        for (m in availableModels) {
            if (!modelsToTry.contains(m)) {
                modelsToTry.add(m)
            }
        }

        var lastException: Exception? = null

        for ((idx, model) in modelsToTry.withIndex()) {
            try {
                Log.i(TAG, "[Anthropic Claude] Attempting model: $model (${idx + 1}/${modelsToTry.size})...")
                val result = executeSingleModel(request, cleanKey, model)
                Log.i(TAG, "[Anthropic Claude] Generation succeeded with model: $model")
                return@withContext result
            } catch (e: AiProviderException) {
                lastException = e
                if (e.statusCode == 404 || e.errorType == AiErrorType.MODEL_UNAVAILABLE || e.statusCode in 500..599) {
                    Log.w(TAG, "[Anthropic Claude] Model $model failed (HTTP ${e.statusCode}: ${e.message}). Trying next model...")
                    continue
                }
                // 401/403/429/invalid key: bubble up so UnifiedAiRouter moves to next provider/tier
                throw e
            } catch (e: IOException) {
                lastException = AiProviderException(
                    errorType = AiErrorType.NETWORK_ERROR,
                    message = "Claude network error: ${e.message}",
                    providerId = providerId,
                    cause = e
                )
            } catch (e: Exception) {
                lastException = e
                Log.w(TAG, "[Anthropic Claude] Model $model error: ${e.message}")
            }
        }

        throw lastException ?: AiProviderException(
            errorType = AiErrorType.MODEL_UNAVAILABLE,
            message = "All Anthropic Claude models failed or were unavailable",
            providerId = providerId
        )
    }

    private fun executeSingleModel(
        request: AiGenerationRequest,
        apiKey: String,
        model: String
    ): AiGenerationResult {
        val rootJson = JSONObject().apply {
            put("model", model)
            put("max_tokens", request.maxTokens.coerceIn(1, 8192))
            put("temperature", request.temperature.toDouble().coerceIn(0.0, 1.0))
            if (!request.systemInstruction.isNullOrBlank()) {
                put("system", request.systemInstruction)
            }
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", request.prompt)
                })
            })
        }

        val httpRequest = Request.Builder()
            .url("$BASE_URL/messages")
            .post(rootJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("x-api-key", apiKey)
            .header("anthropic-version", ANTHROPIC_VERSION)
            .header("Content-Type", "application/json")
            .header("User-Agent", "Yashora/2.0 (Android; BYOK)")
            .build()

        val (code, isSuccessful, bodyString) = httpClient.newCall(httpRequest).execute().use { resp ->
            Triple(resp.code, resp.isSuccessful, resp.body?.string() ?: "")
        }

        if (!isSuccessful) {
            val parsedErrorMsg = try {
                val errJson = JSONObject(bodyString)
                errJson.optJSONObject("error")?.optString("message")
                    ?: errJson.optString("message").ifBlank { null }
            } catch (_: Exception) {
                null
            }

            val errorType = when (code) {
                401, 403 -> AiErrorType.INVALID_API_KEY
                429 -> AiErrorType.RATE_LIMITED
                404 -> AiErrorType.MODEL_UNAVAILABLE
                529, in 500..599 -> AiErrorType.PROVIDER_UNAVAILABLE
                else -> AiErrorType.COMPATIBLE_API_FAILURE
            }

            val finalMessage = parsedErrorMsg?.let { "Claude ($code): $it" }
                ?: "Anthropic Claude API error HTTP $code"

            throw AiProviderException(errorType, finalMessage, providerId, code)
        }

        val json = JSONObject(bodyString)
        val contentArr = json.optJSONArray("content")
        val sb = StringBuilder()
        if (contentArr != null) {
            for (i in 0 until contentArr.length()) {
                val block = contentArr.optJSONObject(i)
                if (block?.optString("type") == "text") {
                    val txt = block.optString("text", "")
                    if (txt.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append("\n")
                        sb.append(txt)
                    }
                }
            }
        }

        val text = sb.toString().trim()
        if (text.isEmpty()) {
            throw AiProviderException(
                errorType = AiErrorType.PROVIDER_UNAVAILABLE,
                message = "Claude returned empty response",
                providerId = providerId
            )
        }

        return AiGenerationResult(
            text = text,
            providerUsed = providerId,
            modelUsed = model,
            rawResponse = bodyString
        )
    }

    override suspend fun testConnection(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().removeSurrounding("\"").removeSurrounding("'")
        try {
            val request = Request.Builder()
                .url("$BASE_URL/models")
                .get()
                .header("x-api-key", cleanKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
                .header("User-Agent", "Yashora/2.0 (Android; BYOK-Test)")
                .build()

            val (code, isSuccessful, bodyString) = httpClient.newCall(request).execute().use { resp ->
                Triple(resp.code, resp.isSuccessful, resp.body?.string() ?: "")
            }

            if (isSuccessful) {
                return@withContext Result.success("Connection Successful (Anthropic Claude active)")
            }

            val parsedErrorMsg = try {
                val errJson = JSONObject(bodyString)
                errJson.optJSONObject("error")?.optString("message")
                    ?: errJson.optString("message").ifBlank { null }
            } catch (_: Exception) {
                null
            }

            val msg = when (code) {
                401, 403 -> parsedErrorMsg ?: "Invalid or unauthorized Anthropic Claude API key."
                429 -> "Rate limit reached or quota exceeded."
                else -> parsedErrorMsg ?: "Returned HTTP $code"
            }
            Result.failure(AiProviderException(AiErrorType.AUTHENTICATION_ERROR, msg, providerId, code))
        } catch (e: Exception) {
            Result.failure(
                AiProviderException(
                    AiErrorType.NETWORK_ERROR,
                    "Network error: ${e.localizedMessage}",
                    providerId,
                    cause = e
                )
            )
        }
    }
}
