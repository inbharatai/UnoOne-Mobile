package com.unoone.agent.ui.viewmodel

import com.unoone.agent.core.latency.*
import com.unoone.agent.voice.VoiceLatency

import com.unoone.agent.core.runtime.GlobalTaskCancellation
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import com.unoone.agent.document.*
import com.unoone.agent.ui.chat.OrganizerIntentPolicy
import com.unoone.agent.ui.chat.ReplyReadController
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.unoone.agent.AgentOrchestrator
import com.unoone.agent.UnoOneApplication
import com.unoone.agent.core.model.InputType
import com.unoone.agent.core.model.Result
import com.unoone.agent.core.model.TimelineStep
import com.unoone.agent.core.runtime.AgentRuntimeController
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.util.Logger
import com.unoone.agent.ui.components.ConfirmationLevel
import com.unoone.agent.voice.VoiceModule
import com.unoone.agent.voice.VoiceRuntimeState
import com.unoone.agent.voice.VoiceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * Coarse device readiness shown as a chip on the Agent screen:
 * - [OFFLINE] (green): TinyASR and offline TTS active, no system fallback, brain loaded — full local stack.
 * - [MODEL_LOADED] (green "LOADED"): the LLM brain is running; voice may be on the system
 *   fallback (a normal condition on most phones, not a model problem). 2026-11-14 owner
 *   direction: the MODEL state must be its own green signal — voice degradation is never
 *   allowed to colour the model-loaded chip amber.
 * - [LIMITED] (amber): no brain running, only voice (offline or system fallback).
 * - [NO_MODEL] (red): no brain and no usable voice.
 */
enum class OfflineMode { OFFLINE, MODEL_LOADED, MODEL_LOADING, LIMITED, NO_MODEL }

/** Pure offline-mode ladder so the UI chip can be regression-tested (see OfflineModeLadderTest). */
object OfflineModeLadder {
    /**
     * Honest chip mapping. 2026-11-14 cure layer 1: with missing speech engines (STT/TTS UNAVAILABLE)
     * and a RESIDENT brain, the previous fall-through `else` labeled the phone "NO MODEL" —
     * factually wrong while the model was loaded. Cure layer 2 (owner, same evening): "when
     * model is loaded it should be green and say loaded" — the MODEL is the thing the chip
     * reports first, so any live brain without offline voice is MODEL_LOADED (green),
     * never amber over voice degradation. LIMITED/amber is reserved for running on voice alone;
     * NO_MODEL (red) for no brain AND no usable voice.
     *
     * 2026-11-15 owner cure layer 3: cold boot flashed "NO MODEL · tap to install" for ~25s
     * while the brain verified + loaded — a false "brain not set up" story while the brain was
     * literally mid-load. When no brain is resident yet but the runtime says it is verifying,
     * loading or transitioning, the chip honestly reports MODEL_LOADING and the
     * "brain not set up" express card stays hidden.
     */
    fun derive(stt: VoiceRuntimeState, tts: VoiceRuntimeState, llm: Boolean, brainBusy: Boolean = false): OfflineMode = when {
        llm && stt == VoiceRuntimeState.OFFLINE && tts == VoiceRuntimeState.OFFLINE -> OfflineMode.OFFLINE
        llm -> OfflineMode.MODEL_LOADED // brain live; voice never downgrades the model signal
        brainBusy -> OfflineMode.MODEL_LOADING
        stt == VoiceRuntimeState.OFFLINE || tts == VoiceRuntimeState.OFFLINE -> OfflineMode.LIMITED
        stt == VoiceRuntimeState.UNAVAILABLE && tts == VoiceRuntimeState.UNAVAILABLE -> OfflineMode.NO_MODEL
        else -> OfflineMode.LIMITED // voice exists only via system fallback; no brain
    }
}


class AgentViewModel(
    private val orchestrator: AgentOrchestrator,
    voiceModule: VoiceModule,
    private val runtimeController: AgentRuntimeController? = null
) : ViewModel() {

    companion object {
        private val STOP_PHRASES = setOf(
            "stop listening", "stop listening now", "that's all", "that's all for now",
            "done listening", "stop the session", "exit listening"
        )
    }

    val timelineSteps: StateFlow<List<TimelineStep>> = orchestrator.timelineSteps
    val isProcessing: StateFlow<Boolean> = orchestrator.isProcessing
    // Chat-first UI: lets the chat screen pin every run to the conversation thread it shows, so
    // recall (last-12-turn) and the on-device transcript ride the same thread. Additive only —
    // when no provider is wired (old lanes/tests), orchestrator falls back to taskId as before.
    fun wireActiveThread(provider: (() -> String?)?) {
        orchestrator.activeThreadIdProvider = provider
    }

    /**
     * Continuity (2026-11-16): a screen leaving composition clears the provider ONLY if it is
     * still its own. Screens used to call wireActiveThread(null) on dispose; during navigation
     * the entering screen wires first and the leaving screen disposes afterwards, so the null
     * wiped the new screen's provider and voice/bubble commands lost the thread on screen.
     */
    fun unwireActiveThread(provider: () -> String?) {
        if (orchestrator.activeThreadIdProvider === provider) orchestrator.activeThreadIdProvider = null
    }
    private var conversationController: com.unoone.agent.conversation.ConversationWorkflowController? = null
    internal var connectedAppsWorkflowId: String? = null
    internal fun conversation(context: Context): com.unoone.agent.conversation.ConversationWorkflowController =
        conversationController ?: com.unoone.agent.conversation.ConversationWorkflowController(
            context.applicationContext, viewModelScope, orchestrator.taskRuntime
        ).also { conversationController = it }
    fun suspendConversationSensitive() { conversationController?.suspendSensitive() }

    private val fallbackEnabled = MutableStateFlow(AgentRuntimeGate.isEnabled())
    val isAgentEnabled: StateFlow<Boolean> =
        runtimeController?.isAgentEnabled ?: fallbackEnabled.asStateFlow()

    // Single shared VoiceModule instance — also used by the orchestrator for speak()
    val voiceModuleInstance: VoiceModule = voiceModule

    // Thread-safe listening state, observable by Compose
    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    private val amplitudeSink: (Float) -> Unit = { _amplitude.value = it }
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<Pair<String, ConfirmationLevel>?>(null)
    val pendingConfirmation: StateFlow<Pair<String, ConfirmationLevel>?> = _pendingConfirmation.asStateFlow()

    // Thread-safe confirmation callback using AtomicReference
    private val confirmationCallback = AtomicReference<((Boolean) -> Unit)?>(null)

    // Offline-mode chip state. Polled by the screen (VoiceModule exposes @Volatile state, not a
    // Flow, so we refresh on a cadence and on lifecycle resume).
    private val _offlineMode = MutableStateFlow(OfflineMode.NO_MODEL)
    val offlineMode: StateFlow<OfflineMode> = _offlineMode.asStateFlow()

    // One explicit tap grants one utterance. Subsequent commands require another tap or keyword.
    private val _isHandsFree = MutableStateFlow(false)
    val isHandsFree: StateFlow<Boolean> = _isHandsFree.asStateFlow()
    private var sessionJob: Job? = null
    private var sessionEpoch = 0L
    private val _hearingNotice = MutableStateFlow("")
    val hearingNotice = _hearingNotice.asStateFlow()
    private suspend fun reportHearingFailure(reason: String) {
        _hearingNotice.value = reason
        orchestrator.surfaceMicRefusal(reason)
        if (AgentRuntimeGate.isEnabled()) voiceModuleInstance.speakAwait(reason)
    }
    private var listeningJob: Job? = null
    private val personalConversationId = java.util.UUID.randomUUID().toString()
    private val _personalResponse = MutableStateFlow("")
    val personalResponse: StateFlow<String> = _personalResponse.asStateFlow()
    private val _personalProcessing = MutableStateFlow(false)
    val personalProcessing: StateFlow<Boolean> = _personalProcessing.asStateFlow()
    private var personalJob: Job? = null
    // Covers preparation and terminal cleanup as well as the worker's busy interval.
    private var typedJob: Job? = null
    private var ocrJob: Job? = null
    private var documentJob: Job? = null
    private var runtimeStateJob: Job? = null
    private val _isReadingReply = MutableStateFlow(false)
    val isReadingReply: StateFlow<Boolean> = _isReadingReply.asStateFlow()
    private val replyReader = ReplyReadController({ voiceModuleInstance.stopSpeaking() }) { _isReadingReply.value = it }
    internal val readAloudReplies get() = orchestrator.readAloudReplies
    fun stopReadAloud() = replyReader.stop()
    fun readReplyAloud(chunks: List<String>) {
        val generation = GlobalTaskCancellation.generation
        replyReader.start(viewModelScope, chunks,
            { AgentRuntimeGate.isEnabled() && generation == GlobalTaskCancellation.generation }) {
            voiceModuleInstance.speakAwait(it) is Result.Success
        }
    }
    private val _organizerRequest = MutableStateFlow<OrganizerIntentPolicy.Request?>(null)
    val organizerRequest: StateFlow<OrganizerIntentPolicy.Request?> = _organizerRequest.asStateFlow()
    fun dismissOrganizerRequest() { _organizerRequest.value = null }
    private fun routeDocumentRequest(text: String): Boolean {
        if (_loadedDocument.value == null || !DocumentSummaryPolicy.isSummaryRequest(text)) return false
        askAboutDocument("")
        return true
    }
    private fun routeOrganizerRequest(text: String): Boolean {
        val request = OrganizerIntentPolicy.route(text) ?: return false
        // 2026-11-16: "morning briefing / organize my day / review my day" used to open a dialog
        // that told the owner to go to another screen and press a button there. They now get the
        // brief itself, in the conversation ("Your day" lane). Only a reminder still opens its
        // review dialog — creating one stays review-gated.
        if (request.kind != OrganizerIntentPolicy.Kind.REMINDER && orchestrator.myDayProvider != null &&
            com.unoone.agent.life.MyDayIntent.match(text) != null) return false
        // A reminder said in a sentence is read and saved by the Keeper lane; the form stays for making one by hand.
        if (request.kind == OrganizerIntentPolicy.Kind.REMINDER && orchestrator.keeperProvider != null) return false
        _organizerRequest.value = request
        return true
    }

    /** Recompute the offline-mode chip from current engine + brain state. Call from the screen. */
    fun refreshOfflineMode() {
        // 2026-11-15 owner cure: report an in-flight brain (verifying/loading/E2B boot load
        // mid-flight) as MODEL_LOADING instead of flashing "NO MODEL · tap to install" at cold
        // boot. The boot load brackets on ModelLoadGate, not the E4B coordinator, so BOTH
        // in-flight signals are consulted.
        val e4bBusy = com.unoone.agent.core.model.E4bRuntimeCoordinator.snapshot().let { snap ->
            snap.state in setOf(
                com.unoone.agent.core.model.E4bRuntimeState.VERIFYING,
                com.unoone.agent.core.model.E4bRuntimeState.LOADING_PHONE,
                com.unoone.agent.core.model.E4bRuntimeState.TRANSITION_TO_BROWSER,
                com.unoone.agent.core.model.E4bRuntimeState.LOADING_BROWSER,
                com.unoone.agent.core.model.E4bRuntimeState.TRANSITION_TO_PHONE,
                com.unoone.agent.core.model.E4bRuntimeState.UNLOADING,
            )
        }
        val brainBusy = e4bBusy || runCatching {
            (com.unoone.agent.UnoOneApplication.appContext as? com.unoone.agent.UnoOneApplication)?.isBrainLoadInFlight() == true
        }.getOrDefault(false)
        _offlineMode.value = OfflineModeLadder.derive(
            voiceModuleInstance.sttState,
            voiceModuleInstance.ttsState,
            orchestrator.isLlmLoaded(),
            brainBusy = brainBusy
        )
    }

    private val voiceRoutes = com.unoone.agent.CaptureRoutingLifetime(viewModelScope)
    private var captureHandle: VoiceModule.CaptureHandle? = null
    private var captureStarting: Any? = null
    private data class PendingText(val text: String, val ingress: com.unoone.agent.task.NativeCommandIngress)
    private val queuedText = java.util.concurrent.atomic.AtomicReference<PendingText?>()
    private val _queueNotice = MutableStateFlow("")
    val queueNotice = _queueNotice.asStateFlow()

    private fun clearQueuedText() {
        queuedText.set(null)
        _queueNotice.value = ""
    }

    private val captureStopRegistration = GlobalTaskCancellation.register(this) { vm ->
        vm.clearQueuedText()
        vm.stopReadAloud()
        vm.cancelDocumentWork()
        vm.dismissOrganizerRequest()
        android.os.Handler(android.os.Looper.getMainLooper()).post { vm.stopHandsFreeSession(announce = false) }
    }
    private val _speechReviews = kotlinx.coroutines.flow.MutableSharedFlow<com.unoone.agent.voice.SpeechReview>(extraBufferCapacity = 1)
    internal val speechReviews: kotlinx.coroutines.flow.SharedFlow<com.unoone.agent.voice.SpeechReview> = _speechReviews
    private var reviewManualInput = false
    private var englishManualInput = false
    private var recordingGeneration: Long? = null
    private var captureTrace: LatencyToken? = null
    private var captureIngress: com.unoone.agent.core.voice.VoiceIngress? = null

    fun startListening(context: Context) {
        if (!AgentRuntimeGate.isEnabled()) return
        if (captureStarting != null || captureHandle != null || _isListening.value) return
        _hearingNotice.value = ""
        val startOwner = Any()
        captureStarting = startOwner
        listeningJob?.cancel()
        VoiceService.foregroundSessionActive = true
        val generation = GlobalTaskCancellation.generation
        recordingGeneration = generation
        listeningJob = viewModelScope.launch {
            try {
            if (generation != GlobalTaskCancellation.generation) return@launch
            if (voiceModuleInstance.isSpeechBusy()) { VoiceService.foregroundSessionActive = false; return@launch }
            captureIngress = orchestrator.unifiedVoice.capture()
            captureTrace = captureIngress?.let { VoiceLatency.recorder.forRequest(it.requestId) }
            VoiceLatency.recorder.mark(captureTrace, LatencyStage.MIC_REQUEST)
            if (captureStarting !== startOwner || generation != GlobalTaskCancellation.generation) return@launch
            val options = com.unoone.agent.ui.chat.MicrophoneOptions
            val inputLocale = options.locale(context)
            reviewManualInput = options.review(context)
            englishManualInput = inputLocale != null || voiceModuleInstance.currentLanguage() == "en"
            val result = voiceModuleInstance.startForegroundCapture(context, viewModelScope, captureTrace, inputLocale) {
                if (com.unoone.agent.voice.ListeningCuePolicy.selected(context) == com.unoone.agent.voice.ListeningCue.SPOKEN) {
                    VoiceLatency.recorder.mark(captureTrace, LatencyStage.CUE_REQUEST)
                    // 2026-11-15 owner cure: when the offline ASR model is missing and the
                    // on-device system recognizer takes over, the engage is spoken honestly —
                    // never a silent move off the fully-offline lane.
                    val cueText = if (inputLocale != null) "Listening on this device. Say one command."
                    else if (voiceModuleInstance.systemSttFallbackEngaged())
                        com.unoone.agent.voice.SystemSttFallbackPolicy.NOTICE
                    else "Listening. Say one command."
                    check(voiceModuleInstance.speakAwait(cueText, trace = captureTrace) !is Result.Error)
                }
                check(captureStarting === startOwner && generation == GlobalTaskCancellation.generation)
            }
            if (result is Result.Success) {
                captureHandle = result.data
                _isListening.value = true
            } else if (result is Result.Error) {
                VoiceService.foregroundSessionActive = _isHandsFree.value
                VoiceLatency.recorder.closeCapture(captureTrace, LatencyOutcome.FAILED)
                Logger.w("Failed to start recording: ${result.message}")
                // 2026-11-15 owner cure: a refused mic start used to surface NOTHING — the chip
                // showed "Listening" and dead air followed. The refusal is now spoken and
                // recorded as one visible timeline step.
                _hearingNotice.value = result.message
                orchestrator.surfaceMicRefusal(result.message)
                runCatching { voiceModuleInstance.speakAwait(result.message) }
            }
            } finally { if (captureStarting === startOwner) captureStarting = null }
        }
    }

    fun stopListening() {
        val owner = captureHandle ?: return
        val captured = captureIngress ?: return
        val trace = captureTrace
        val generation = captured.captureGlobalGeneration
        if (!_isListening.value) return
        _isListening.value = false
        _amplitude.value = 0f
        listeningJob?.cancel()
        listeningJob = viewModelScope.launch {
            var routed = false
            try {
                VoiceLatency.recorder.mark(trace, LatencyStage.ENDPOINT_DECISION, reason = LatencyReason.MANUAL)
                val result = voiceModuleInstance.stopAndTranscribe(owner, trace)
                voiceRoutes.retire(owner, captureHandle) {
                    captureHandle = null
                    captureStarting = null
                    listeningJob = null
                    VoiceService.foregroundSessionActive = false
                }
                if (result is Result.Success && com.unoone.agent.voice.VoiceControlPolicy.isStop(result.data)) { routed = true; routeVoiceInput(result.data, captured, trace); return@launch }
                if (generation != GlobalTaskCancellation.generation || !AgentRuntimeGate.isEnabled()) return@launch
                if (result is Result.Success && result.data.isNotBlank()) {
                    val review = if (captured.liveReviewId == null)
                        com.unoone.agent.voice.VoiceVocabulary.review(result.data, reviewManualInput, englishManualInput)
                    else null
                    if (review != null) {
                        // No execution, approval, automatic replay or history write from a suspected mishearing.
                        _speechReviews.emit(review)
                    } else if (!com.unoone.agent.voice.UtteranceCompletionPolicy.reliable(result.data, voiceModuleInstance.lastSttConfidence)) {
                        reportHearingFailure(com.unoone.agent.voice.UtteranceCompletionPolicy.UNCLEAR)
                    } else {
                        routed = true
                        routeVoiceInput(result.data, captured, trace)
                    }
                } else if (result is Result.Error) {
                    reportHearingFailure("I could not transcribe that. Try again or choose UnoOne offline in Settings, Appearance and voice.")
                } else {
                    reportHearingFailure("I did not catch any words. Please try again.")
                }
            } finally {
                if (!routed) VoiceLatency.recorder.closeCapture(trace)
                voiceRoutes.retire(owner, captureHandle) {
                    voiceModuleInstance.discardCapture(owner)
                    captureHandle = null
                    VoiceService.foregroundSessionActive = false
                }

            }
        }
    }

    /**
     * C3: Cancel the in-flight command (or the pending system-permission command) and un-brick the
     * UI. Always callable — the blind user is never trapped in a stuck "Reading screen" / processing
     * state. Delegates to the orchestrator which cancels the run, clears the pending command, and
     * speaks "Stopped."
     */
    private fun routeVoiceInput(text: String, captured: com.unoone.agent.core.voice.VoiceIngress, trace: LatencyToken? = null): Job {
        val ingress = orchestrator.captureCommandIngress()
        // Route conversational cards on the native ingress gesture, not after voiceRoutes queues.
        val routed = AgentRuntimeGate.isEnabled() && captured.captureGlobalGeneration == GlobalTaskCancellation.generation &&
            captured.liveReviewId == null && (routeDocumentRequest(text) || conversationController?.beginCurrentRequest(text) == true || routeOrganizerRequest(text))
        return voiceRoutes.route {
            try {
                if (routed) return@route
                kotlinx.coroutines.withContext(CurrentLatencyContext(trace) + ingress) { orchestrator.unifiedVoice.accept(captured.copy(transcript = text), trace) }
            } finally { VoiceLatency.recorder.closeCapture(trace) }
        }
    }

    fun cancelCommand() {
        clearQueuedText()
        // A job cancelled before dispatch never enters its finally block.
        val previous = typedJob
        typedJob = null
        previous?.cancel()
        personalJob?.cancel()
        conversationController?.stopAll()
        stopReadAloud()
        cancelDocumentWork()
        dismissOrganizerRequest()
        orchestrator.cancelCurrentCommand()
    }

    // ---- C4: Read Screen via MediaProjection (in-app consent, no MIUI settings bounce) ----------
    // ML Kit text recognizer is lazy inside OcrControl, so construction is cheap and safe at first use.
    private val ocrDelegate = lazy {
        com.unoone.agent.phonecontrol.OcrControl(com.unoone.agent.UnoOneApplication.appContext)
    }

    private val ocrControl by ocrDelegate

    /** Last Read Screen OCR text (null until a read completes); surfaced in the UI for sighted users. */
    private val _lastReadScreenText = MutableStateFlow<String?>(null)
    val lastReadScreenText: StateFlow<String?> = _lastReadScreenText.asStateFlow()

    /**
     * C4: Read the screen via MediaProjection (in-app one-tap consent) + on-device OCR, then SPEAK
     * the result. This is the eyes-free Read Screen path that never bounces to MIUI Accessibility
     * settings and never leaves `isProcessing` stuck — a clean request→result Activity flow with a
     * spoken result. Falls back to a spoken instruction if consent is denied. The Accessibility-based
     * `read_screen` tool stays available for cross-app reading when Accessibility is enabled.
     */
    fun readScreenViaMediaProjection(context: Context) {
        if (!AgentRuntimeGate.isEnabled()) return
        // One-shot consent listener. ScreenshotPermissionActivity writes the granted MediaProjection
        // into ScreenshotCapture.mediaProjection and fires this callback on grant/deny.
        com.unoone.agent.phonecontrol.ScreenshotCapture.permissionListener = { granted ->
            if (granted) {
                orchestrator.unifiedVoice.clear()
                viewModelScope.launch { voiceModuleInstance.speakAwait("Permission granted. Make a new screen request to continue.") }
            } else {
                viewModelScope.launch {
                    runCatching {
                        voiceModuleInstance.speakAwait("Screen reading needs your permission. Tap read screen again to allow it, or say stop.")
                    }
                }
            }
        }
        if (com.unoone.agent.phonecontrol.ScreenshotCapture.hasPermission()) {
            runOcrAndSpeak()
        } else {
            com.unoone.agent.screenshot.ScreenshotPermissionActivity.launch(context)
        }
    }

    private fun runOcrAndSpeak() {
        ocrJob?.cancel()
        ocrJob = viewModelScope.launch(Dispatchers.IO) {
            // recognizeScreen() calls the blocking ScreenshotCapture.captureScreen() (~500ms poll),
            // so it must run off the main thread.
            val result = ocrControl.recognizeScreen()
            val spoken = when (result) {
                is Result.Success -> result.data.trim().ifBlank { "I couldn't see any text on the screen." }
                is Result.Error -> "I couldn't read the screen. ${result.message}"
            }
            _lastReadScreenText.value = (result as? Result.Success)?.data
            runCatching { voiceModuleInstance.speakAwait(spoken) }
        }
    }

    // ---- C8: load a PDF / image / Excel / HTML / text file for the brain to read + work on --------
    private val documentDelegate = lazy {
        com.unoone.agent.phonecontrol.document.DocumentLoader(com.unoone.agent.UnoOneApplication.appContext)
    }

    private val documentLoader by documentDelegate

    private val documentFillEngine by lazy {
        com.unoone.agent.phonecontrol.document.DocumentFillEngine(com.unoone.agent.UnoOneApplication.appContext)
    }
    private var documentFillSourceUri: Uri? = null

    private val _editableDocument = MutableStateFlow<com.unoone.agent.phonecontrol.document.EditableDocumentTemplate?>(null)
    val editableDocument: StateFlow<com.unoone.agent.phonecontrol.document.EditableDocumentTemplate?> =
        _editableDocument.asStateFlow()

    private val _isFillingDocument = MutableStateFlow(false)
    val isFillingDocument: StateFlow<Boolean> = _isFillingDocument.asStateFlow()

    private val _documentFillMessage = MutableStateFlow("")
    val documentFillMessage: StateFlow<String> = _documentFillMessage.asStateFlow()

    private val _documentFillPickerRequest = MutableStateFlow<String?>(null)
    val documentFillPickerRequest: StateFlow<String?> = _documentFillPickerRequest.asStateFlow()

    fun consumeDocumentFillPickerRequest() {
        _documentFillPickerRequest.value = null
    }

    fun inspectDocumentForFilling(uri: Uri, mimeType: String?) {
        if (!AgentRuntimeGate.isEnabled()) return
        if (_isFillingDocument.value) return
        _isFillingDocument.value = true
        _documentFillMessage.value = "Inspecting document fields offline…"
        documentJob?.cancel()
        documentJob = viewModelScope.launch(Dispatchers.IO) {
            when (val result = documentFillEngine.inspect(uri, mimeType)) {
                is Result.Success -> {
                    documentFillSourceUri = uri
                    _editableDocument.value = result.data
                    _documentFillMessage.value = "Found ${result.data.fields.size} editable field(s)."
                    val labels = result.data.fields.take(5).joinToString { it.label }
                    runCatching {
                        voiceModuleInstance.speakAwait(
                            "Loaded ${result.data.displayName}. Found ${result.data.fields.size} editable fields: $labels. Fill them, then save a new copy."
                        )
                    }
                }
                is Result.Error -> {
                    documentFillSourceUri = null
                    _editableDocument.value = null
                    _documentFillMessage.value = result.message
                    runCatching { voiceModuleInstance.speakAwait("I couldn't prepare that document. ${result.message}") }
                }
            }
            _isFillingDocument.value = false
        }
    }

    fun fillDocumentCopy(outputUri: Uri, values: Map<String, String>) {
        if (!AgentRuntimeGate.isEnabled()) return
        val source = documentFillSourceUri ?: return
        val template = _editableDocument.value ?: return
        if (_isFillingDocument.value) return
        _isFillingDocument.value = true
        _documentFillMessage.value = "Writing and verifying a new copy…"
        documentJob?.cancel()
        documentJob = viewModelScope.launch(Dispatchers.IO) {
            when (val result = documentFillEngine.fillCopy(source, outputUri, template, values)) {
                is Result.Success -> {
                    _documentFillMessage.value =
                        "Saved ${result.data.displayName}; verified ${result.data.fieldsWritten} field(s). Original unchanged."
                    runCatching {
                        voiceModuleInstance.speakAwait(
                            "Done. Saved ${result.data.displayName} with ${result.data.fieldsWritten} verified fields. The original was not changed."
                        )
                    }
                }
                is Result.Error -> {
                    _documentFillMessage.value = result.message
                    runCatching { voiceModuleInstance.speakAwait("The document was not saved. ${result.message}") }
                }
            }
            _isFillingDocument.value = false
        }
    }

    fun clearEditableDocument() {
        documentFillSourceUri = null
        _editableDocument.value = null
        _documentFillMessage.value = ""
    }

    /** The currently loaded document (name + extracted text), or null. Surfaced in the UI. */
    private val _loadedDocument = MutableStateFlow<com.unoone.agent.core.document.ExtractedDoc?>(null)
    val loadedDocument: StateFlow<com.unoone.agent.core.document.ExtractedDoc?> = _loadedDocument.asStateFlow()

    /** Loading-in-progress flag so the UI can show a spinner during OCR/Parsing. */
    private val _isLoadingDocument = MutableStateFlow(false)
    val isLoadingDocument: StateFlow<Boolean> = _isLoadingDocument.asStateFlow()
    private val _documentSummary = MutableStateFlow<DocumentSummaryPolicy.Summary?>(null)
    val documentSummary: StateFlow<DocumentSummaryPolicy.Summary?> = _documentSummary.asStateFlow()
    private val _documentStatus = MutableStateFlow("")
    val documentStatus: StateFlow<String> = _documentStatus.asStateFlow()
    private val _documentReview = MutableStateFlow<DocumentOutputReview?>(null)
    val documentReview: StateFlow<DocumentOutputReview?> = _documentReview.asStateFlow()
    private val _documentOutputBusy = MutableStateFlow(false)
    val documentOutputBusy: StateFlow<Boolean> = _documentOutputBusy.asStateFlow()
    private var documentOutputJob: Job? = null
    private val documentEpoch = java.util.concurrent.atomic.AtomicLong()
    private val documentReviewAuthority = DocumentReviewAuthority(AgentRuntimeGate::isEnabled) { GlobalTaskCancellation.generation }

    private fun documentAllowed(epoch: Long, generation: Long) = AgentRuntimeGate.isEnabled() &&
        epoch == documentEpoch.get() && generation == GlobalTaskCancellation.generation

    private fun cancelDocumentWork() {
        documentEpoch.incrementAndGet()
        documentJob?.cancel(); documentJob = null
        // A committed note cannot be undone. Do not invent a cancelled-save receipt.
        documentOutputJob?.cancel()
        documentReviewAuthority.invalidate()
        _documentReview.value = null
        _isLoadingDocument.value = false
        _isFillingDocument.value = false
        _documentOutputBusy.value = false
        if (_loadedDocument.value != null || _documentSummary.value != null) _documentStatus.value = "Stopped. Any already-committed note/share handoff cannot be undone; check Notes before retrying."
    }


    private val confirmationSink: (String, (Boolean) -> Unit) -> Unit = { message, callback ->
        val level = if (message.startsWith("SECURITY CHECK")) ConfirmationLevel.STRONG_CONFIRM
            else ConfirmationLevel.CONFIRM
        confirmationCallback.set(callback)
        _pendingConfirmation.value = message to level
    }
    private val documentFillSink: (String) -> Unit = { format -> _documentFillPickerRequest.value = format.lowercase() }

    /*
     * IMPORTANT: this is deliberately the only init block, and it stays below every state holder,
     * job reference, lazy controller and transient field used by clearTransientStateForDisable().
     * StateFlow collectors launched on Dispatchers.Main.immediate may receive the persisted value
     * before the constructor returns, so moving only the crashing field would leave another
     * initialization-order trap behind.
     */
    init {
        orchestrator.setVoiceModule(voiceModuleInstance)
        // Main.immediate can deliver the initial value during construction.
        viewModelScope.launch {
            isProcessing.collect { busy -> if (!busy) drainQueuedText() }
        }

        voiceModuleInstance.onAmplitude = amplitudeSink

        orchestrator.onConfirmationRequired = confirmationSink
        orchestrator.onDocumentFillRequest = documentFillSink

        runtimeController?.let { controller ->
            runtimeStateJob = viewModelScope.launch {
                controller.isAgentEnabled.collect { enabled ->
                    if (!enabled) clearTransientStateForDisable()
                }
            }
        }
    }

    /** Bounded selected-source loading only. Source never enters command routing or chat logs. */
    fun loadDocument(context: Context, uri: Uri, mimeType: String?) {
        if (!AgentRuntimeGate.isEnabled() || _documentOutputBusy.value) return
        clearDocument()
        val epoch = documentEpoch.get()
        val generation = GlobalTaskCancellation.generation
        _isLoadingDocument.value = true
        _documentStatus.value = "Reading selected document locally…"
        documentJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = documentLoader.load(uri, mimeType)
                currentCoroutineContext().ensureActive()
                if (!documentAllowed(epoch, generation)) return@launch
                when (result) {
                    is Result.Success -> {
                        _loadedDocument.value = result.data
                        _documentStatus.value = "Loaded ${result.data.text.length} characters. Review the source, then summarize locally." +
                            if (result.data.truncated) " Only a bounded first part was extracted." else ""
                    }
                    is Result.Error -> _documentStatus.value = "Could not read this document. It may be unsupported, oversized, unreadable or permission was denied. No summary was produced."
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) {
                if (documentAllowed(epoch, generation)) _documentStatus.value = "Document unavailable. Reselect a supported PDF/text file; no source content was logged."
            } finally { if (epoch == documentEpoch.get()) _isLoadingDocument.value = false }
        }
    }

    fun clearDocument() {
        cancelDocumentWork()
        _loadedDocument.value = null
        _documentSummary.value = null
        _documentStatus.value = ""
    }

    /** Deterministic local extract, never VOICE/TEXT/MODEL command admission. Questions are
     * explicitly unsupported; no model/cloud fallback and no tool dispatch from source text. */
    fun askAboutDocument(question: String) {
        if (!AgentRuntimeGate.isEnabled() || _documentOutputBusy.value) return
        val doc = _loadedDocument.value ?: return
        val epoch = documentEpoch.incrementAndGet()
        val generation = GlobalTaskCancellation.generation
        documentJob?.cancel()
        documentReviewAuthority.invalidate()
        _documentReview.value = null
        _documentSummary.value = null
        _isLoadingDocument.value = true
        _documentStatus.value = "Selecting source sentences offline…"
        documentJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                val summary = DocumentSummaryPolicy.summarize(doc, question)
                currentCoroutineContext().ensureActive()
                if (documentAllowed(epoch, generation)) {
                    _documentSummary.value = summary
                    _documentStatus.value = "Review the extract below. Nothing has been saved or shared."
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { if (documentAllowed(epoch, generation)) _documentStatus.value = "No readable text to summarize. Try another document." }
            finally { if (epoch == documentEpoch.get()) _isLoadingDocument.value = false }
        }
    }

    fun reviewDocumentOutput(action: DocumentOutputAction) {
        if (!AgentRuntimeGate.isEnabled() || _documentOutputBusy.value) return
        val summary = _documentSummary.value ?: return
        _documentReview.value = documentReviewAuthority.issue(summary, action)
    }
    fun dismissDocumentReview() { documentReviewAuthority.invalidate(); _documentReview.value = null }

    /** Only the native confirmation gesture consumes this exact one-shot review. */
    fun confirmDocumentOutput(context: Context, review: DocumentOutputReview) {
        if (_documentOutputBusy.value || !documentReviewAuthority.consume(review, _documentSummary.value)) return
        _documentReview.value = null
        val epoch = documentEpoch.get()
        if (!documentAllowed(epoch, review.generation)) { _documentStatus.value = "Review expired after Stop/disable. Review again."; return }
        _documentOutputBusy.value = true
        documentOutputJob = viewModelScope.launch {
            try {
                when (review.action) {
                    DocumentOutputAction.SAVE_NOTE -> {
                        val id = kotlinx.coroutines.withContext(Dispatchers.IO) {
                            val db = com.unoone.agent.di.DatabaseProvider.getDatabase(context.applicationContext)
                            db.withTransaction {
                                currentCoroutineContext().ensureActive()
                                check(documentAllowed(epoch, review.generation))
                                val row = com.unoone.agent.storage.entity.NoteEntity(
                                    title = ("Summary: " + review.summary.sourceName).take(200),
                                    content = review.summary.noteBody(), tags = "document-summary")
                                val rowId = db.noteDao().insert(row)
                                check(documentAllowed(epoch, review.generation)) // rollback on observed revocation
                                check(db.noteDao().getById(rowId)?.content == row.content)
                                currentCoroutineContext().ensureActive()
                                check(documentAllowed(epoch, review.generation))
                                rowId
                            }
                        }
                        // Same encrypted Room/outbox behavior as native Notes; no provider/tool invocation.
                        kotlinx.coroutines.withContext(Dispatchers.IO) {
                            if (documentAllowed(epoch, review.generation))
                                (context.applicationContext as? UnoOneApplication)?.vaultMirror?.onNoteCreated(id)
                        }
                        if (documentAllowed(epoch, review.generation)) _documentStatus.value = "Saved local note #$id; content read back. No external delivery claimed."
                    }
                    DocumentOutputAction.SHARE -> {
                        check(documentAllowed(epoch, review.generation))
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, review.summary.noteBody())
                        }
                        // Main-thread foreground gesture, not automatic sharing. Chooser destination
                        // and final send remain Android/the user's responsibility.
                        check(documentAllowed(epoch, review.generation))
                        context.startActivity(android.content.Intent.createChooser(send, "Share reviewed document summary"))
                        _documentStatus.value = "Share sheet opened. Destination choice, sending and delivery are not verified."
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) {
                if (documentAllowed(epoch, review.generation)) _documentStatus.value = "Save/share could not be verified. Check Notes before retrying; nothing is automatically retried."
            } finally { if (epoch == documentEpoch.get()) _documentOutputBusy.value = false }
        }
    }

    /** Automatically endpoint a single requested utterance and return the mic to keyword spotting. */
    fun toggleHandsFreeSession(context: Context) {
        if (_isHandsFree.value) {
            stopHandsFreeSession()
        } else {
            startHandsFreeSession(context)
        }
    }

    fun startHandsFreeSession(context: Context) {
        if (!AgentRuntimeGate.isEnabled()) return
        if (_isHandsFree.value || captureStarting != null || captureHandle != null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Logger.w("AgentViewModel: cannot start hands-free session — RECORD_AUDIO not granted")
            return
        }
        // C5: single mic owner — tell the background KWS loop to release its recorder so the two
        // AudioRecord instances don't fight for the mic (the prior "listen is slow/erratic" cause).
        VoiceService.foregroundSessionActive = true
        val epoch = ++sessionEpoch
        _hearingNotice.value = ""
        _isHandsFree.value = true
        _isListening.value = false
        sessionJob = viewModelScope.launch {
            try {
                // Finish the cue before opening the mic. Running these concurrently let UnoOne
                // transcribe its own "I'm listening" prompt as the user's command.
                if (com.unoone.agent.voice.ListeningCuePolicy.selected(context) == com.unoone.agent.voice.ListeningCue.SPOKEN)
                    voiceModuleInstance.speakAwait("I'm listening. Say a command.")
                if (epoch != sessionEpoch || !_isHandsFree.value || !AgentRuntimeGate.isEnabled()) return@launch
                val generation = GlobalTaskCancellation.generation
                val captured = orchestrator.unifiedVoice.capture()
                val trace = VoiceLatency.recorder.forRequest(captured.requestId)
                VoiceLatency.recorder.mark(trace, LatencyStage.MIC_REQUEST)
                val utterance = try { captureUtterance(context, trace) }
                catch (e: kotlinx.coroutines.CancellationException) { VoiceLatency.recorder.closeCapture(trace); throw e }
                catch (_: Exception) {
                    VoiceLatency.recorder.closeCapture(trace, LatencyOutcome.FAILED)
                    if (epoch == sessionEpoch) reportHearingFailure("Listening stopped. Check hearing and speech in Settings.")
                    return@launch
                }
                if (utterance.isNullOrBlank() || generation != GlobalTaskCancellation.generation ||
                    !AgentRuntimeGate.isEnabled() || !_isHandsFree.value || epoch != sessionEpoch ||
                    utterance.lowercase().trim() in STOP_PHRASES) {
                    VoiceLatency.recorder.closeCapture(trace)
                    return@launch
                }
                // The routed job owns the trace and runs independently of this mic session.
                VoiceService.foregroundSessionActive = false
                routeVoiceInput(utterance, captured, trace)
            } finally {
                if (epoch == sessionEpoch) {
                    _isListening.value = false
                    _isHandsFree.value = false
                    _amplitude.value = 0f
                    VoiceService.foregroundSessionActive = false
                }
            }
        }
    }

    fun stopHandsFreeSession(announce: Boolean = true) {
        voiceRoutes.stop()
        orchestrator.unifiedVoice.clear()
        val wasActive = _isHandsFree.value
        _isHandsFree.value = false
        sessionJob?.cancel()
        sessionJob = null
        listeningJob?.cancel()
        captureStarting = null
        captureHandle?.let { voiceModuleInstance.discardCapture(it) }
        captureHandle = null
        _isListening.value = false
        _amplitude.value = 0f
        // Release the mic back to the background KWS loop.
        VoiceService.foregroundSessionActive = false
        if (wasActive && announce && AgentRuntimeGate.isEnabled()) viewModelScope.launch {
            // Offline synthesis is CPU-heavy; keep it off the UI thread and wait for playback so a
            // rapid start/stop cannot trigger a watchdog stall or overlap the next recording.
            runCatching { voiceModuleInstance.speakAwait("Stopped listening.") }
        }
    }

    /**
     * C5: record one utterance with VAD-based end-of-speech detection, then transcribe it. Returns
     * the transcript (trimmed) or null/blank when nothing was captured. Uses [amplitude] (fed by the
     * recorder's amplitude callback) to detect speech and trailing silence.
     */
    private suspend fun captureUtterance(context: Context, trace: LatencyToken?): String? {
        if (captureHandle != null || captureStarting != null) return null
        _amplitude.value = 0f
        VoiceService.foregroundSessionActive = true
        val start = voiceModuleInstance.startForegroundCapture(context, viewModelScope, trace)
        if (start is Result.Error) {
            reportHearingFailure(start.message)
            return null
        }
        val owner = (start as Result.Success).data
        captureHandle = owner
        _isListening.value = true
        var completed = false
        var speechStarted = false
        var silenceSince = 0L
        val loopStart = android.os.SystemClock.elapsedRealtime()
        try {
            // Cancellation surfaces at delay() below (CancellationException); _isHandsFree gates exit.
            while (
                _isHandsFree.value &&
                (android.os.SystemClock.elapsedRealtime() - loopStart) < com.unoone.agent.voice.VoiceActivityPolicy.MAX_UTTERANCE_MS
            ) {
                delay(75)
                if (voiceModuleInstance.finalResultReady(owner)) { completed = true; break }
                val amp = _amplitude.value
                if (com.unoone.agent.voice.VoiceActivityPolicy.isSpeech(amp)) {
                    speechStarted = true
                    silenceSince = 0L
                } else if (speechStarted) {
                    if (silenceSince == 0L) silenceSince = android.os.SystemClock.elapsedRealtime()
                    if (
                        android.os.SystemClock.elapsedRealtime() - silenceSince >=
                        com.unoone.agent.voice.VoiceActivityPolicy.TRAILING_SILENCE_MS
                    ) { completed = true; break }
                } else if (android.os.SystemClock.elapsedRealtime() - loopStart >=
                    com.unoone.agent.voice.UtteranceCompletionPolicy.ONSET_MS) break
            }
        VoiceLatency.recorder.mark(trace, LatencyStage.ENDPOINT_DECISION)
        _isListening.value = false
        val res = voiceModuleInstance.stopAndTranscribe(owner, trace)
        if (res is Result.Error) {
            reportHearingFailure("I could not transcribe that. Try again or choose UnoOne offline in Settings, Appearance and voice.")
            return null
        }
        val transcript = (res as? Result.Success)?.data?.trim()
        // Preserve exact emergency Stop and existing explicit hands-free exit controls.
        if (transcript != null && (com.unoone.agent.voice.VoiceControlPolicy.isStop(transcript) || transcript.lowercase() in STOP_PHRASES)) return transcript
        if (!completed || !com.unoone.agent.voice.UtteranceCompletionPolicy.reliable(transcript, voiceModuleInstance.lastSttConfidence)) {
            if (speechStarted && !completed) reportHearingFailure(com.unoone.agent.voice.UtteranceCompletionPolicy.SHORTER_CUE)
            else if (!transcript.isNullOrBlank()) reportHearingFailure(com.unoone.agent.voice.UtteranceCompletionPolicy.UNCLEAR)
            return null
        }
        return transcript
        } finally {
            voiceRoutes.retire(owner, captureHandle) {
                voiceModuleInstance.discardCapture(owner)
                captureHandle = null
                _isListening.value = false
                VoiceService.foregroundSessionActive = _isHandsFree.value
            }
        }
    }

    fun clearPersonalResponse() {
        if (_personalProcessing.value) personalJob?.cancel()
        _personalResponse.value = ""
    }
    fun onPersonalTextCommand(context: Context, text: String, reviewed: com.unoone.agent.personal.ReviewedPersonalDraft? = null) {
        if (!AgentRuntimeGate.isEnabled() || _personalProcessing.value) return
        _personalProcessing.value = true
        _personalResponse.value = ""
        personalJob = viewModelScope.launch {
            try {
                val response = com.unoone.agent.personal.PersonalExecutionAdapter(context.applicationContext, orchestrator.taskRuntime)
                    .respond(text, personalConversationId, reviewed)
                _personalResponse.value = "RESPONDED · ${response.binding.agentId} · persona revision ${response.binding.personaRevision}\n${response.text}"
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { _personalResponse.value = "Personal run unavailable or revoked. Unlock/review and explicitly retry. No command fallback or automatic replay." }
            finally { _personalProcessing.value = false }
        }
    }

    fun onTextCommand(text: String) {
        if (!AgentRuntimeGate.isEnabled() || text.isBlank()) return
        if (com.unoone.agent.voice.VoiceControlPolicy.routeStop(text, ::cancelCommand)) return
        val ingress = orchestrator.captureCommandIngress()
        if (isProcessing.value || typedJob != null) {
            val previous = queuedText.getAndSet(PendingText(text, ingress))
            _queueNotice.value = if (previous == null) "Queued. I’ll run this when the current request finishes."
                else "Replaced the queued request with your latest message."
            return
        }
        clearQueuedText()
        dispatchText(text, ingress)
    }

    private fun drainQueuedText() {
        if (isProcessing.value || typedJob != null) return
        val next = queuedText.getAndSet(null) ?: return
        _queueNotice.value = ""
        if (next.ingress.stopGeneration == GlobalTaskCancellation.generation && AgentRuntimeGate.isEnabled()) {
            dispatchText(next.text, next.ingress)
        }
    }

    private fun dispatchText(text: String, ingress: com.unoone.agent.task.NativeCommandIngress) {
        if (routeDocumentRequest(text) || conversationController?.beginCurrentRequest(text) == true || routeOrganizerRequest(text)) return
        // Install ownership before Main.immediate can run (and possibly finish) the command.
        val job = viewModelScope.launch(ingress, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                orchestrator.processCommand(text, InputType.TEXT, ingress.stopGeneration)
            } finally {
                if (typedJob === currentCoroutineContext()[Job]) {
                    typedJob = null
                    drainQueuedText()
                }
            }
        }
        typedJob = job
        job.start()
    }

    fun onQuickAction(label: String) = onTextCommand(when (label) {
        "Create Note" -> "Create a note"
        "Open Chrome" -> "Open Chrome"
        "Calendar" -> "Open calendar"
        "Open App" -> "Open WhatsApp"
        else -> label
    })

    fun respondToConfirmation(allowed: Boolean) {
        confirmationCallback.getAndSet(null)?.invoke(allowed)
        _pendingConfirmation.value = null
    }

    fun disableAgent() {
        conversationController?.stopAll()
        clearTransientStateForDisable()
        runtimeController?.disableAgent()
        fallbackEnabled.value = false
    }

    private fun clearTransientStateForDisable() {
        clearQueuedText()
        stopReadAloud()
        clearDocument()
        dismissOrganizerRequest()
        sessionJob?.cancel()
        sessionJob = null
        listeningJob?.cancel()
        listeningJob = null
        personalJob?.cancel()
        personalJob = null
        _personalResponse.value = ""
        _personalProcessing.value = false
        typedJob?.cancel()
        typedJob = null
        ocrJob?.cancel()
        ocrJob = null
        documentJob?.cancel()
        documentJob = null

        stopHandsFreeSession(announce = false)
        runCatching { voiceModuleInstance.stopSpeaking() }
        orchestrator.shutdownForDisable()

        _isListening.value = false
        _isHandsFree.value = false
        _amplitude.value = 0f
        confirmationCallback.set(null)
        _pendingConfirmation.value = null
        _isLoadingDocument.value = false
        _isFillingDocument.value = false
        _loadedDocument.value = null
        documentFillSourceUri = null
        _editableDocument.value = null
        _documentFillPickerRequest.value = null
        _documentFillMessage.value = ""
        _lastReadScreenText.value = null
        com.unoone.agent.phonecontrol.ScreenshotCapture.permissionListener = null
    }

    fun enableAgent() {
        runtimeController?.enableAgent()
        fallbackEnabled.value = true
    }

    override fun onCleared() {
        // Only clear our own sink: a newer screen may already have installed its own.
        if (voiceModuleInstance.onAmplitude === amplitudeSink) voiceModuleInstance.onAmplitude = null
        conversationController?.close()
        captureStopRegistration.close()
        stopReadAloud()
        cancelDocumentWork()
        stopHandsFreeSession(announce = false)
        super.onCleared()
        // Do NOT release voiceModuleInstance here — it is the application-scoped shared
        // instance owned by UnoOneApplication. Releasing it would destroy the VoiceModule
        // used by the orchestrator and the debug broadcast receiver.
        // C4: release the OCR recognizer if it was ever spun up.
        if (ocrDelegate.isInitialized()) runCatching { ocrControl.release() }
        // C8: release the document loader's OCR recognizer.
        if (documentDelegate.isInitialized()) runCatching { documentLoader.release() }
        runtimeStateJob?.cancel()
        runtimeStateJob = null
        if (orchestrator.onDocumentFillRequest === documentFillSink) orchestrator.onDocumentFillRequest = null
        if (orchestrator.onConfirmationRequired === confirmationSink) orchestrator.onConfirmationRequired = null
        confirmationCallback.getAndSet(null)?.invoke(false)
    }
}
