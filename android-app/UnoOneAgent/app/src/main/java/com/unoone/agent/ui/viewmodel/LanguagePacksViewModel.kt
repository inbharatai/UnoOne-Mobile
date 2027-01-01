package com.unoone.agent.ui.viewmodel

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import com.unoone.agent.languagepacks.LanguageOperationGate
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.unoone.agent.core.model.Result
import com.unoone.agent.languagepacks.LanguagePackManager
import com.unoone.agent.languagepacks.LanguagePackOperationResult
import com.unoone.agent.languagepacks.LanguagePackStatus
import com.unoone.agent.voice.VoiceLanguage
import com.unoone.agent.voice.VoiceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


data class LanguagePackRow(
    val id: String,
    val languageCode: String,
    val displayName: String,
    val nativeName: String,
    val version: String,
    val status: LanguagePackStatus,
    val installed: Boolean,
    val healthy: Boolean,
    val verified: Boolean,
    val downloadable: Boolean,
    val required: Boolean,
    val removable: Boolean,
    val active: Boolean,
    val notes: String,
    val healthSummary: String
)

data class LanguagePackProgress(
    val packId: String,
    val modelId: String,
    val percent: Int,
    val message: String
)

internal fun voiceLanguageActivationSucceeded(
    sttResult: Result<Unit>,
    ttsResult: Result<Unit>
): Boolean = sttResult is Result.Success && ttsResult is Result.Success

internal fun isExposedVoiceLanguage(languageCode: String): Boolean =
    VoiceLanguage.isSupported(languageCode.substringBefore('-').lowercase())

/** User-facing language-pack orchestration over the lower-level model installer. */
class LanguagePacksViewModel(context: Context) : ViewModel() {

    private val appContext = context.applicationContext
    private val manager = LanguagePackManager(appContext)
    private val prefs = appContext.getSharedPreferences(VoiceLanguage.PREF_NAME, Context.MODE_PRIVATE)

    private val _rows = MutableStateFlow<List<LanguagePackRow>>(emptyList())
    val rows: StateFlow<List<LanguagePackRow>> = _rows.asStateFlow()

    private val _busyPackId = MutableStateFlow<String?>(null)
    val busyPackId: StateFlow<String?> = _busyPackId.asStateFlow()

    private val _progress = MutableStateFlow<LanguagePackProgress?>(null)
    val progress: StateFlow<LanguagePackProgress?> = _progress.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    data class Consent(val packId: String, val identity: String, val summary: String, val activationOnly: Boolean)
    private val _consent = MutableStateFlow<Consent?>(null)
    val consent: StateFlow<Consent?> = _consent.asStateFlow()
    fun requestConsent(packId: String, activationOnly: Boolean = false) = operate(packId) {
        val review = withContext(Dispatchers.IO) { manager.review(packId) }
        _consent.value = Consent(packId, review.identity, review.summary + "\nCurrently resident speech RAM ESTIMATE: ${com.unoone.agent.voice.VoiceModule.residentSpeechEstimateBytes()} bytes. This is added to candidates at admission; no estimate override is granted.", activationOnly)
    }
    fun dismissConsent() { _consent.value = null }
    fun confirmConsent(allowMetered: Boolean) {
        val review = _consent.value ?: return
        _consent.value = null
        viewModelScope.launch {
            val accepted = withContext(Dispatchers.IO) { manager.approve(review.packId, review.identity, allowMetered) }
            if (!accepted) _message.value = "Consent/profile or storage changed; review again. Agent must be enabled."
            else if (review.activationOnly) activate(review.packId) else install(review.packId)
        }
    }
    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
          operations.run {
           try {
            val voice = (appContext as? com.unoone.agent.UnoOneApplication)?.sharedVoiceModule
            val activeCode = VoiceLanguage.normalize(prefs.getString(VoiceLanguage.PREF_KEY, VoiceLanguage.DEFAULT))
            _rows.value = manager.states()
                .filter { state -> isExposedVoiceLanguage(state.descriptor.languageCode) }
                .map { state ->
                    val descriptor = state.descriptor
                    val runtimeCode = descriptor.languageCode.substringBefore('-').lowercase()
                    LanguagePackRow(
                        id = descriptor.id,
                        languageCode = descriptor.languageCode,
                        displayName = descriptor.displayName,
                        nativeName = descriptor.nativeName,
                        version = descriptor.version,
                        status = descriptor.status,
                        installed = state.installed,
                        healthy = state.healthy,
                        verified = state.verified,
                        downloadable = descriptor.downloadable,
                        required = descriptor.required,
                        removable = descriptor.removable,
                        active = runtimeCode == activeCode && state.verified &&
                            voice?.isSttInitialized() == true && voice.isTtsInitialized(),
                        notes = descriptor.notes,
                        healthSummary = when {
                            descriptor.requiredModelIds.isEmpty() -> "No qualified model files configured"
                            state.healthy && state.verified -> "Installed and hash-verified"
                            state.healthy -> "Installed; one or more files are not hash-verified"
                            state.unhealthyModelIds.isNotEmpty() -> "Repair required: ${state.unhealthyModelIds.joinToString()}"
                            state.missingModelIds.isNotEmpty() -> "Missing: ${state.missingModelIds.joinToString()}"
                            else -> "Not installed"
                        }
                    )
                }
           } catch (e: CancellationException) { throw e }
             catch (_: Exception) { _message.value = "Language status unavailable; retained files have not been removed." }
          }
        }
    }

    // Screen operation serialization only. Native activation is owned by VoiceModule for ALL callers.
    companion object { private val operations = LanguageOperationGate() }

    private fun operate(packId: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            operations.run(
                onBegin = { _busyPackId.value = packId; _message.value = null },
                onFinish = { _progress.value = null; _busyPackId.value = null; refresh() }
            ) {
                try { action() }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { if (_message.value == null) _message.value = "Language operation failed; files retained. Retry or repair the pack." }
            }
        }
    }

    fun install(packId: String) = operate(packId) {
        val result = manager.install(packId) { modelId, percent, text ->
            val part = when (modelId) {
                "tinyasr-hi" -> "TinyASR · Hindi recognition"
                "tinyasr-en" -> "TinyASR · English recognition"
                "sherpa-kws-en" -> "Hey Uno wake word"
                "sherpa-tts-en" -> if (text.endsWith(".zip")) "Pronunciation dictionary" else "English voice"
                else -> "Offline speech"
            }
            val status = if (percent < 100) "$part · $percent%" else "Checking and preparing files…"
            _progress.value = LanguagePackProgress(packId, modelId, percent, status)
        }
        _message.value = when (result) {
            is LanguagePackOperationResult.Staged -> result.message
            is LanguagePackOperationResult.Success -> result.message
            is LanguagePackOperationResult.Failure -> result.message
        }
        if (result is LanguagePackOperationResult.Success || result is LanguagePackOperationResult.Staged) {
            // Cold rows expose Download (not Activate). Complete that explicit user request by
            // attempting the exact same native activation; failed smoke remains visibly staged.
            val pack = manager.find(packId) ?: error("Unknown language pack")
            val runtimeCode = pack.languageCode.substringBefore('-').lowercase()
            require(VoiceLanguage.isSupported(runtimeCode))
            val shared = (appContext as? com.unoone.agent.UnoOneApplication)?.sharedVoiceModule
                ?: error("Voice runtime unavailable")
            _progress.value = LanguagePackProgress(packId, "", 100, "Testing speech recognition and playback…")
            val (stt, tts) = shared.reinitForLanguage("", runtimeCode, activateStaged = true)
            _message.value = if (voiceLanguageActivationSucceeded(stt, tts))
                "${pack.displayName} is ready for offline conversations."
            else "${pack.displayName} speech unavailable. ${(stt as? Result.Error)?.message ?: (tts as? Result.Error)?.message.orEmpty()} Files retained."
        }
    }

    fun uninstall(packId: String) = operate(packId) {
        val pack = manager.find(packId)
        val active = VoiceLanguage.normalize(prefs.getString(VoiceLanguage.PREF_KEY, VoiceLanguage.DEFAULT))
        if (pack?.languageCode?.substringBefore('-') == active) {
            _message.value = "Activate another language before removing the active pack."
        } else {
            _message.value = when (val result = manager.uninstall(packId)) {
                is LanguagePackOperationResult.Staged -> result.message
                is LanguagePackOperationResult.Success -> result.message
                is LanguagePackOperationResult.Failure -> result.message
            }
        }
    }

    fun activate(packId: String) = operate(packId) {
        val pack = manager.find(packId) ?: error("Unknown language pack")
        val runtimeCode = pack.languageCode.substringBefore('-').lowercase()
        require(VoiceLanguage.isSupported(runtimeCode))
        val sharedVoice = (appContext as? com.unoone.agent.UnoOneApplication)?.sharedVoiceModule
            ?: error("Voice runtime unavailable")
        // Staged is NOT installed. The shared native owner verifies and smokes exact staged roots.
        val (stt, tts) = sharedVoice.reinitForLanguage("", runtimeCode, activateStaged = true)
        _message.value = if (voiceLanguageActivationSucceeded(stt, tts))
            "${pack.displayName} is ready for offline conversations."
        else "Offline activation failed. ${(stt as? Result.Error)?.message ?: (tts as? Result.Error)?.message.orEmpty()} Files retained."
    }

    fun clearMessage() {
        _message.value = null
    }
}
