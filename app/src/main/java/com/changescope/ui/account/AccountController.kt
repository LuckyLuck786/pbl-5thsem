package com.changescope.ui.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.changescope.BuildConfig
import com.changescope.ai.AiProvider
import com.changescope.data.DeviceCode
import com.changescope.data.SecureStore
import com.changescope.data.Services
import com.changescope.domain.DeltaError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** GitHub sign-in (OAuth device flow or a personal access token) and the opt-in AI provider settings. */
class AccountController(private val scope: CoroutineScope, private val s: Services) {
    var login by mutableStateOf(if (s.signedIn) s.prefs.getString(KEY_LOGIN, null) ?: "signed in" else null); private set
    var device by mutableStateOf<DeviceCode?>(null); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    private var deviceJob: Job? = null

    val clientId: String = BuildConfig.GITHUB_CLIENT_ID
    val deviceFlowAvailable get() = clientId.isNotBlank()

    /** Saves a personal access token after confirming it works. */
    fun savePat(token: String) {
        val t = token.trim()
        if (t.length < MIN_TOKEN || t.any { it.isWhitespace() }) { error = "That does not look like a GitHub token."; return }
        verifyAndStore(t)
    }

    fun startDeviceFlow() {
        if (!deviceFlowAvailable) return
        deviceJob?.cancel()
        deviceJob = scope.launch {
            error = null
            try {
                val code = withContext(Dispatchers.IO) { s.github.startDeviceFlow(clientId) }
                device = code
                val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
                var interval = code.interval
                while (System.currentTimeMillis() < deadline) {
                    delay(interval * 1000L)
                    val token = withContext(Dispatchers.IO) { s.github.pollDeviceFlow(clientId, code.deviceCode) }
                    if (token != null) { device = null; verifyAndStore(token); return@launch }
                    interval = maxOf(interval, code.interval)
                }
                throw DeltaError("The sign-in code expired. Start again.", "EXPIRED")
            } catch (e: CancellationException) {
                throw e
            } catch (e: DeltaError) {
                device = null; error = e.message
            }
        }
    }

    fun cancelDeviceFlow() { deviceJob?.cancel(); device = null }

    fun signOut() {
        s.secure.put(SecureStore.GITHUB_TOKEN, null)
        s.prefs.edit().remove(KEY_LOGIN).apply()
        login = null
    }

    private fun verifyAndStore(token: String) {
        scope.launch {
            busy = true; error = null
            try {
                s.secure.put(SecureStore.GITHUB_TOKEN, token)
                val who = withContext(Dispatchers.IO) { s.github.viewer() }
                s.prefs.edit().putString(KEY_LOGIN, who).apply()
                login = who
            } catch (e: DeltaError) {
                s.secure.put(SecureStore.GITHUB_TOKEN, null)
                error = e.message
            } finally { busy = false }
        }
    }

    // ------------------------------------------------------------- AI explanations (opt-in)

    var provider by mutableStateOf(runCatching { AiProvider.valueOf(s.prefs.getString(KEY_PROVIDER, AiProvider.GROK.name)!!) }.getOrDefault(AiProvider.GROK)); private set
    var consent by mutableStateOf(s.prefs.getBoolean(KEY_CONSENT, false)); private set
    val keyStatus = mutableStateMapOf<AiProvider, String>()

    fun selectProvider(p: AiProvider) { provider = p; s.prefs.edit().putString(KEY_PROVIDER, p.name).apply() }
    fun allowSending(on: Boolean) { consent = on; s.prefs.edit().putBoolean(KEY_CONSENT, on).apply() }
    fun model(p: AiProvider): String = s.prefs.getString("ai_model_${p.name}", null) ?: p.defaultModel
    fun setModel(p: AiProvider, m: String) { s.prefs.edit().putString("ai_model_${p.name}", m.trim().ifEmpty { p.defaultModel }).apply() }
    fun key(p: AiProvider): String? = s.secure.get(secretName(p))
    fun hasKey(p: AiProvider) = key(p) != null
    fun setKey(p: AiProvider, key: String) { s.secure.put(secretName(p), key.trim().ifEmpty { null }); keyStatus.remove(p) }

    /** Sends a one-line prompt to check the key and model; no code is sent. */
    fun testKey(p: AiProvider) {
        val k = key(p) ?: run { keyStatus[p] = "No key saved."; return }
        keyStatus[p] = "Testing..."
        scope.launch {
            keyStatus[p] = try {
                val reply = withContext(Dispatchers.IO) { s.ai.explain(p, model(p), k, "Reply with the single word OK.") }
                "Works: model ${model(p)} replied \"${reply.trim().take(40)}\"."
            } catch (e: DeltaError) { e.message ?: "Failed." }
        }
    }

    private fun secretName(p: AiProvider) = when (p) {
        AiProvider.GROK -> SecureStore.GROK_KEY
        AiProvider.GROQ -> SecureStore.GROQ_KEY
        AiProvider.GEMINI -> SecureStore.GEMINI_KEY
    }

    companion object {
        private const val KEY_LOGIN = "github_login"
        private const val KEY_PROVIDER = "ai_provider"
        private const val KEY_CONSENT = "ai_consent"
        private const val MIN_TOKEN = 20
    }
}
