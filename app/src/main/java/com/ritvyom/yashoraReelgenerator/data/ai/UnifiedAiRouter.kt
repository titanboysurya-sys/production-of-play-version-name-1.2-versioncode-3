package com.ritvyom.yashoraReelgenerator.data.ai

import android.content.Context
import android.util.Log
import com.ritvyom.yashoraReelgenerator.data.local.PreferencesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified Multi-Provider BYOK Router & Fallback Coordinator.
 *
 * ARCHITECTURAL MANDATES:
 * 1. ZERO-DATA-LEAK: Raw API keys stay exclusively in SecureAiCredentialStore on-device.
 * 2. ORDERED FALLBACK: If Primary fails due to eligible error (Auth, Quota, Rate Limit, Network),
 *    smoothly switches to Secondary configured providers without dropping user workflows.
 * 3. GRACEFUL RECOVERY: Automatically respects cooldowns and circuit breaker rules.
 */
class UnifiedAiRouter(
    private val context: Context,
    val credentialStore: SecureAiCredentialStore,
    private val preferencesManager: PreferencesManager
) {

    companion object {
        private const val TAG = "UnifiedAiRouter"
        private const val COOLDOWN_DURATION_MS = 60_000L // 1 minute cooldown on quota trip
    }

    private val adapters: Map<ProviderId, AiProviderAdapter> = mapOf(
        ProviderId.GEMINI to GeminiProviderAdapter(),
        ProviderId.XAI to XAiGrokProviderAdapter(),
        ProviderId.GROQ to GroqProviderAdapter(),
        ProviderId.OPENAI to OpenAiProviderAdapter(),
        ProviderId.DEEPSEEK to DeepSeekProviderAdapter(),
        ProviderId.CLAUDE to ClaudeProviderAdapter()
    )

    // Observable states for UI
    private val _providerConfigs = MutableStateFlow<Map<ProviderId, AiProviderConfig>>(emptyMap())
    val providerConfigs: StateFlow<Map<ProviderId, AiProviderConfig>> = _providerConfigs.asStateFlow()

    private val providerCooldowns = ConcurrentHashMap<ProviderId, Long>()
    private val isInitialized = AtomicBoolean(false)

    init {
        loadConfigs()
    }

    private fun cleanKey(raw: String): String =
        raw.trim().removeSurrounding("\"").removeSurrounding("'")

    private fun isKeySyntacticallyUsable(raw: String): Boolean {
        val cleaned = cleanKey(raw)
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

    /**
     * Initializes and loads configs for user-provided BYOK keys only.
     * Built-in .env keys stay private for internal Tier 2 fallback and are NEVER stored in UI-readable slots.
     */
    fun loadConfigs() {
        // Purge any legacy non-user-provided (.env) keys from credentialStore
        try {
            credentialStore.purgeNonUserProvidedKeys()
        } catch (_: Exception) {}

        val configs = mutableMapOf<ProviderId, AiProviderConfig>()
        ProviderId.values().forEachIndexed { index, providerId ->
            val hasUserKey = credentialStore.hasUserApiKey(providerId)
            val cooldown = providerCooldowns[providerId] ?: 0L
            val isCooling = cooldown > System.currentTimeMillis()

            val status = when {
                !hasUserKey -> ProviderStatus.NOT_CONNECTED
                isCooling -> ProviderStatus.QUOTA_LIMITED
                else -> ProviderStatus.READY
            }

            configs[providerId] = AiProviderConfig(
                providerId = providerId,
                isEnabled = true,
                priorityIndex = index,
                status = status,
                hasValidKey = hasUserKey,
                isUserProvided = hasUserKey,
                cooldownUntilTimestamp = cooldown
            )
        }
        _providerConfigs.value = configs
    }

    /**
     * Updates an API key securely for a provider and refreshes configs.
     * Always treats user inputs as user-provided BYOK overrides.
     */
    fun setApiKey(providerId: ProviderId, apiKey: String) {
        if (apiKey.isBlank()) {
            credentialStore.removeApiKey(providerId)
            UserAiUsageTracker.resetUserUsage(providerId)
        } else {
            val wasUser = credentialStore.isUserProvided(providerId)
            credentialStore.saveApiKey(providerId, apiKey.trim(), isUserProvided = true)
            if (!wasUser) {
                UserAiUsageTracker.resetUserUsage(providerId)
            }
        }
        // Reset cooldown
        providerCooldowns.remove(providerId)
        loadConfigs()
    }

    /**
     * Removes an API key.
     */
    fun removeApiKey(providerId: ProviderId) {
        credentialStore.removeApiKey(providerId)
        UserAiUsageTracker.resetUserUsage(providerId)
        providerCooldowns.remove(providerId)
        loadConfigs()
    }

    /**
     * Quick connection test for a provider.
     */
    suspend fun testProvider(providerId: ProviderId): Result<String> = withContext(Dispatchers.IO) {
        val adapter = adapters[providerId] ?: return@withContext Result.failure(Exception("Adapter not found"))
        val key = credentialStore.getUserApiKey(providerId)
        if (key.isBlank()) {
            return@withContext Result.failure(Exception("No API key entered for ${providerId.displayName}"))
        }

        val result = adapter.testConnection(key)
        if (result.isSuccess) {
            updateProviderStatus(providerId, ProviderStatus.CONNECTED)
        } else {
            updateProviderStatus(providerId, ProviderStatus.INVALID_KEY, result.exceptionOrNull()?.message)
        }
        result
    }

    private fun updateProviderStatus(providerId: ProviderId, status: ProviderStatus, reason: String? = null) {
        val current = _providerConfigs.value.toMutableMap()
        val old = current[providerId] ?: AiProviderConfig(providerId)
        current[providerId] = old.copy(
            status = status,
            lastFailureReason = reason,
            lastTestedTimestamp = System.currentTimeMillis()
        )
        _providerConfigs.value = current
    }

    /**
     * Executes generation with intelligent fallback across all configured providers.
     * Guarantees that if any provider fails for ANY reason, the chain never stops
     * and continues through all available candidates until output is produced.
     */
    suspend fun executeWithFallback(
        request: AiGenerationRequest,
        preferredProvider: ProviderId? = null,
        allowUnifiedApiFailover: Boolean = true
    ): AiGenerationResult = withContext(Dispatchers.IO) {
        val priorityOrder = listOf(
            ProviderId.GROQ,
            ProviderId.OPENAI,
            ProviderId.CLAUDE,
            ProviderId.DEEPSEEK,
            ProviderId.XAI,
            ProviderId.GEMINI
        )

        // =========================================================================
        // TIER 1: User's personal BYOK Keys (Always prioritized first)
        // Includes keys stored in SecureAiCredentialStore AND PreferencesManager.geminiApiKeyFlow
        // =========================================================================
        val appGeminiKey = try { cleanKey(com.ritvyom.yashoraReelgenerator.BuildConfig.GEMINI_API_KEY) } catch (_: Exception) { "" }
        val appGroqKey = try { cleanKey(com.ritvyom.yashoraReelgenerator.BuildConfig.GROQ_API_KEY) } catch (_: Exception) { "" }

        val userCandidates = mutableListOf<Pair<ProviderId, String>>()
        if (preferredProvider != null && credentialStore.isUserProvided(preferredProvider) && credentialStore.hasApiKey(preferredProvider)) {
            val key = cleanKey(credentialStore.getApiKey(preferredProvider))
            if (isKeySyntacticallyUsable(key)) userCandidates.add(preferredProvider to key)
        }
        priorityOrder.forEach { p ->
            if (p != preferredProvider && credentialStore.isUserProvided(p) && credentialStore.hasApiKey(p)) {
                val key = cleanKey(credentialStore.getApiKey(p))
                if (isKeySyntacticallyUsable(key) && !userCandidates.any { it.first == p && it.second == key }) {
                    userCandidates.add(p to key)
                }
            }
        }
        // Also check PreferencesManager for a user-entered Gemini key not yet in SecureAiCredentialStore
        try {
            val prefGeminiKey = cleanKey(preferencesManager.geminiApiKeyFlow.first())
            if (isKeySyntacticallyUsable(prefGeminiKey) &&
                prefGeminiKey != appGeminiKey &&
                !userCandidates.any { it.first == ProviderId.GEMINI && it.second == prefGeminiKey }
            ) {
                userCandidates.add(ProviderId.GEMINI to prefGeminiKey)
            }
        } catch (_: Exception) {}

        var lastException: Exception? = null

        for ((index, candidate) in userCandidates.withIndex()) {
            val (providerId, key) = candidate
            val cooldown = providerCooldowns[providerId] ?: 0L
            if (cooldown > System.currentTimeMillis()) {
                Log.i(TAG, "[Tier 1: User BYOK] Skipping $providerId (In cooldown until $cooldown)")
                continue
            }

            val adapter = adapters[providerId] ?: continue
            try {
                Log.i(TAG, "[Tier 1: User BYOK] Executing request with user's personal $providerId key...")
                val result = adapter.generate(request, key)
                providerCooldowns.remove(providerId)
                updateProviderStatus(providerId, ProviderStatus.READY)

                val estTokens = (request.prompt.length + result.text.length) / 4
                UserAiUsageTracker.recordUserRequest(
                    providerId = providerId,
                    isSuccess = true,
                    model = result.modelUsed.ifBlank { adapter.defaultModel },
                    estimatedTokens = estTokens
                )
                return@withContext result.copy(isFallbackUsed = index > 0)
            } catch (e: TimeoutCancellationException) {
                lastException = e
                Log.w(TAG, "[Tier 1: User BYOK] User's $providerId timed out. Proceeding to next candidate/tier...")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                Log.w(TAG, "[Tier 1: User BYOK] User's $providerId key failed (${e.message}). Proceeding to next candidate/tier...")

                UserAiUsageTracker.recordUserRequest(
                    providerId = providerId,
                    isSuccess = false,
                    model = adapter.defaultModel,
                    errorMessage = e.message
                )

                if (e is AiProviderException) {
                    if (e.errorType == AiErrorType.RATE_LIMITED || e.errorType == AiErrorType.QUOTA_EXCEEDED) {
                        providerCooldowns[providerId] = System.currentTimeMillis() + 15_000L
                        updateProviderStatus(providerId, ProviderStatus.QUOTA_LIMITED, e.message)
                    } else if (e.errorType == AiErrorType.INVALID_API_KEY || e.errorType == AiErrorType.AUTHENTICATION_ERROR) {
                        updateProviderStatus(providerId, ProviderStatus.INVALID_KEY, e.message)
                    }
                }
                continue
            }
        }

        // =========================================================================
        // TIER 2: App's Internal .env Built-in Keys (Groq -> Gemini)
        // Used when user keys are absent, expired, invalid, or quota-exhausted.
        // =========================================================================
        val envCandidates = mutableListOf<Pair<ProviderId, String>>()
        if (isKeySyntacticallyUsable(appGroqKey) && !userCandidates.any { it.second == appGroqKey }) {
            envCandidates.add(ProviderId.GROQ to appGroqKey)
        }
        if (isKeySyntacticallyUsable(appGeminiKey) && !userCandidates.any { it.second == appGeminiKey }) {
            envCandidates.add(ProviderId.GEMINI to appGeminiKey)
        }

        for ((pId, envKey) in envCandidates) {
            val adapter = adapters[pId] ?: continue
            try {
                Log.i(TAG, "[Tier 2: App .env] Attempting fallback with App's internal $pId key...")
                val result = adapter.generate(request, envKey)
                Log.i(TAG, "[Tier 2: App .env] Generation succeeded using App's internal $pId key!")
                return@withContext result.copy(isFallbackUsed = true)
            } catch (e: TimeoutCancellationException) {
                lastException = e
                Log.w(TAG, "[Tier 2: App .env] App's internal $pId timed out. Proceeding to next candidate/Tier 3...")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                Log.w(TAG, "[Tier 2: App .env] App's internal $pId key failed (${e.message}). Proceeding to next candidate/Tier 3...")
            }
        }

        // =========================================================================
        // TIER 3: Firebase AI Logic (Google AI Developer Backend & Vertex AI)
        // Requires NO .env API key; authenticates via google-services.json + App Check.
        // =========================================================================
        if (allowUnifiedApiFailover) {
            try {
                Log.i(TAG, "[Tier 3: Firebase AI] Attempting Firebase AI Logic / Vertex AI fallback...")
                val vertexText = com.ritvyom.yashoraReelgenerator.data.remote.UnifiedApiClient.executeSecondaryVertexAIGenerate(
                    prompt = request.prompt,
                    systemInstruction = request.systemInstruction,
                    allowDeterministicFallback = false,
                    temperature = request.temperature,
                    maxOutputTokens = request.maxTokens.coerceAtLeast(512),
                    responseMimeType = request.responseMimeType
                )
                if (vertexText.isNotBlank()) {
                    Log.i(TAG, "[Tier 3: Firebase AI] Firebase AI Logic / Vertex AI generation succeeded!")
                    return@withContext AiGenerationResult(
                        text = vertexText,
                        providerUsed = ProviderId.GEMINI,
                        modelUsed = "firebase-ai-logic",
                        isFallbackUsed = true
                    )
                }
            } catch (e: TimeoutCancellationException) {
                lastException = e
                Log.e(TAG, "[Tier 3: Firebase AI] Firebase AI Logic / Vertex AI fallback timed out: ${e.message}", e)
            } catch (e: CancellationException) {
                throw e
            } catch (vertexEx: Exception) {
                lastException = vertexEx
                Log.e(TAG, "[Tier 3: Firebase AI] Firebase AI Logic / Vertex AI fallback failed: ${vertexEx.message}", vertexEx)
            }
        }

        // If all configured providers and failovers were exhausted, throw lastException
        throw lastException ?: AiProviderException(
            errorType = AiErrorType.PROVIDER_UNAVAILABLE,
            message = "All AI tiers (User BYOK, App .env, and Firebase AI Logic) were unable to fulfill this request."
        )
    }

    /**
     * Checks if at least one AI provider has an active key or Firebase configured.
     */
    fun hasAnyActiveProvider(): Boolean {
        val appGeminiKey = try { cleanKey(com.ritvyom.yashoraReelgenerator.BuildConfig.GEMINI_API_KEY) } catch (_: Exception) { "" }
        val appGroqKey = try { cleanKey(com.ritvyom.yashoraReelgenerator.BuildConfig.GROQ_API_KEY) } catch (_: Exception) { "" }
        val hasValidAppKey = isKeySyntacticallyUsable(appGeminiKey) || isKeySyntacticallyUsable(appGroqKey)
        val hasFirebase = try {
            com.ritvyom.yashoraReelgenerator.YashoraApplication.getInstance()?.let {
                com.google.firebase.FirebaseApp.getApps(it).isNotEmpty()
            } ?: false
        } catch (_: Exception) { false }
        return ProviderId.values().any { credentialStore.hasUserApiKey(it) } || hasValidAppKey || hasFirebase
    }

    /**
     * Checks if the user has explicitly entered their own API key for ANY provider
     * (in SecureAiCredentialStore or PreferencesManager).
     */
    fun hasAnyUserProvidedKey(): Boolean {
        if (ProviderId.values().any { credentialStore.hasUserApiKey(it) }) {
            return true
        }
        return try {
            val prefKey = cleanKey(kotlinx.coroutines.runBlocking { preferencesManager.geminiApiKeyFlow.first() })
            val appGeminiKey = try { cleanKey(com.ritvyom.yashoraReelgenerator.BuildConfig.GEMINI_API_KEY) } catch (_: Exception) { "" }
            isKeySyntacticallyUsable(prefKey) && prefKey != appGeminiKey
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns true if a specific provider has a key explicitly entered by the user.
     */
    fun isUserConfigured(providerId: ProviderId): Boolean {
        return credentialStore.hasUserApiKey(providerId)
    }
}
