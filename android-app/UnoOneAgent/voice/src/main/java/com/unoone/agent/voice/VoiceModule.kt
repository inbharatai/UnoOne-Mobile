package com.unoone.agent.voice

import com.unoone.agent.core.latency.*
import android.content.Context
import com.unoone.agent.core.model.Result
import com.unoone.agent.core.model.errorOrNull
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.util.Logger
import com.unoone.agent.voice.recorder.AudioRecorder
import com.unoone.agent.voice.stt.AndroidSttEngine
import com.unoone.agent.voice.stt.SherpaSttEngine
import com.unoone.agent.voice.stt.SttMode
import com.unoone.agent.voice.tts.SherpaTtsEngine
import com.unoone.agent.voice.tts.TtsPlayer
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Which STT/TTS runtime is active. Used by the offline-mode indicator and the voice test screen
 * to tell the user whether they are running fully offline (SHERPA), on the emergency system
 * fallback (SYSTEM_FALLBACK — not truly offline), or have no engine (UNAVAILABLE).
 */
enum class VoiceRuntimeState { SHERPA, SYSTEM_FALLBACK, UNAVAILABLE }

class VoiceModule(private val context: Context) {

    private val recorder = AudioRecorder()
    @Volatile private var sttEngine: SherpaSttEngine? = null
    @Volatile private var ttsEngine: SherpaTtsEngine? = null
    @Volatile private var activeSttKey: String = ""
    @Volatile private var activeTtsKey: String = ""
    @Volatile private var androidStt: AndroidSttEngine? = null
    private val ttsPlayer = TtsPlayer(context)

    // Sherpa is the default. The Android system SpeechRecognizer is used ONLY as an explicit,
    // opt-in emergency fallback — never silently. This keeps the "fully offline" promise honest.
    @Volatile private var useAndroidStt = false

    /** Same stored choice for recording, wake fallback checks and the voice settings UI. */
    var allowSystemSttFallback: Boolean
        get() = SystemSttFallbackPolicy.enabled(context)
        set(value) = SystemSttFallbackPolicy.setEnabled(context, value)

    @Volatile
    var sttState: VoiceRuntimeState = VoiceRuntimeState.UNAVAILABLE
        private set

    @Volatile
    var ttsState: VoiceRuntimeState = VoiceRuntimeState.UNAVAILABLE
        private set

    /** Confidence of the last STT result (0..1). 0 when empty/failed/uninitialized. Drives the retry prompt. */
    @Volatile
    var lastSttConfidence: Float = 0f
        private set

    // audioAdmission is process-wide: switching excludes capture/TTS from every module.
    private val captureOwnership = CaptureSessionController()
    private val closed = captureOwnership.closed
    private val speechGeneration = QueuedSpeechGeneration()
    private val speechInFlight = java.util.concurrent.atomic.AtomicInteger(0)
    fun isSpeechBusy(): Boolean = speechInFlight.get() > 0 || VoiceService.isAgentSpeaking()

    class CaptureHandle internal constructor() : CaptureSessionController.Session() { internal var pauseOwner: Any? = null }
    private val cleanupScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private var legacyCaptureOwner: CaptureHandle? = null
    private val globalStopRegistration = com.unoone.agent.core.runtime.GlobalTaskCancellation.register(this) {
        it.stopRecording() // authority revocation is synchronous; native joins remain on IO
        it.stopSpeaking()
    }

    /** A fresh capability is returned only after native admission succeeds. */
    fun startCapture(context: Context, scope: CoroutineScope, trace: LatencyToken? = null, inputLocale: String? = null): Result<CaptureHandle> {
        if (closed.get() || speechRoutingUncertain || languageChanging || !SpeechNativeSafety.isSafe()) return Result.Error("Voice module is shut down or routing is uncertain")
        val handle = CaptureHandle()
        VoiceLatency.recorder.mark(trace, LatencyStage.MIC_START_REQUEST)
        return when (val result = captureOwnership.acquire(handle, { stopRecordingNative(); Unit }) { if (closed.get()) Result.Error("Voice module is shut down") else startRecordingNative(context, scope, inputLocale) }) {
            is Result.Error -> result
            is Result.Success -> {
                if (handle.revoked.get() || closed.get()) {
                    discardCapture(handle)
                    return Result.Error("Voice capture revoked during start")
                }
                if (activeSttJob.get() == null) VoiceLatency.recorder.mark(trace, LatencyStage.MIC_RECORDING_CONFIRMED)
                Result.Success(handle)
            }
        }
    }

    /** Claims before the cue, then waits for the actual passive recorder drain ACK.
     *  The pause claim carries a liveness probe: before a handle exists the claiming Job is
     *  alive-or-absent (never assumed dead); once retained, the probe tracks the capture itself —
     *  a leaked, revoked or replaced capture can no longer hold the mic hostage. */
    suspend fun startForegroundCapture(context: Context, scope: CoroutineScope, trace: LatencyToken? = null,
        inputLocale: String? = null, cue: suspend () -> Unit = {}): Result<CaptureHandle> {
        val pause = Any()
        val claimingJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        val alive = java.util.concurrent.atomic.AtomicReference<(() -> Boolean)?>(
            { claimingJob == null || claimingJob.isActive })
        if (!VoiceService.claimPassivePause(pause) { alive.get()?.invoke() ?: true }) return Result.Error("Microphone busy")
        var retained = false
        try {
            if (!VoiceService.yieldPassiveCapture(pause)) return Result.Error("Microphone drain not acknowledged")
            cue()
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val result = startCapture(context, scope, trace, inputLocale)
            if (result is Result.Success) {
                val handle = result.data
                alive.set({ captureOwnership.current() === handle && !handle.revoked.get() })
                handle.pauseOwner = pause; retained = true
            }
            return result
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (failure: Exception) { return Result.Error("Capture admission failed", failure) }
        finally { if (!retained) VoiceService.releasePassivePause(pause) }
    }

    /** Revoke synchronously; native stop/drain never blocks the UI caller. */
    fun discardCapture(handle: CaptureHandle) {
        handle.revoked.set(true)
        cleanupScope.launch {
            captureOwnership.matching(handle) { activeSttJob.get()?.cancel() }
            drainCapture(handle)
        }
    }

    private suspend fun drainCapture(handle: CaptureHandle) = withContext(NonCancellable + Dispatchers.IO) {
        captureOwnership.drain(handle) {
            val job = activeSttJob.get()
            stopRecordingNative()
            job?.cancelAndJoin()
            val acknowledged = if (job != null) androidStt?.isDrainAcknowledged() == true else recorder.isDrainAcknowledged()
            if (acknowledged) activeSttJob.compareAndSet(job, null)
            if (acknowledged) handle.pauseOwner?.let { VoiceService.releasePassivePause(it) }
            acknowledged
        }
    }

    suspend fun stopAndTranscribe(handle: CaptureHandle, trace: LatencyToken? = null): Result<String> {
        try {
            if (handle.revoked.get()) return Result.Error("Voice capture revoked")
            val result = captureOwnership.use(handle, { Result.Error("Voice capture revoked") }) {
                stopAndTranscribeOwned(handle, trace)
            }
            return if (handle.revoked.get()) Result.Error("Voice capture revoked") else result
        } finally { drainCapture(handle) }
    }

    /** Android recognition may finalize without ever reporting an amplitude. */
    fun finalResultReady(owner: CaptureHandle): Boolean =
        captureOwnership.current() === owner && activeSttJob.get()?.isCompleted == true

    private val activeSttJob = AtomicReference<Deferred<Result<String>>?>(null)
    private val isRecordingFlag = AtomicBoolean(false)
    @Volatile var onAmplitude: ((Float) -> Unit)? = null

    init {
        // Initialize the universal Android TTS player immediately (used as the emergency TTS path).
        ttsPlayer.initialize(context)
        recorder.onAmplitude = ::dispatchAmplitude
    }

    private fun dispatchAmplitude(amplitude: Float) {
        onAmplitude?.invoke(amplitude)
    }

    /**
     * Ensure bilingual STT and the selected reply-language TTS are initialized.
     *
     * Input recognition is deliberately independent from [lang]. Switching English/Hindi therefore
     * replaces only TTS and never tears down/reloads the 300M bilingual recognizer.
     */
    companion object {
        fun residentSpeechEstimateBytes(): Long = SpeechNativeSafety.residentBytes()
        private val audioAdmission = Any()
        @Volatile private var languageChanging = false
        internal suspend fun <T> withSpeechLifecycle(action: suspend (() -> Unit) -> T): T = languageOwner.run { checkOwner ->
            val admit = { checkOwner(); check(AgentRuntimeGate.isEnabled()) { "Agent disabled" }; SpeechNativeSafety.requireSafe() }
            admit()
            action(admit)
        }
        internal suspend fun <T> closeSpeechLifecycle(action: () -> T): T = languageOwner.close(action)
        // Shared across all VoiceModule instances and every caller (UI, speech, diagnostics, boot).
        private val languageOwner = SpeechTransactionOwner {
            com.unoone.agent.core.runtime.GlobalTaskCancellation.generation
        }
        // Unacknowledged close survives module recreation: another caller must not allocate over it.
        private val uncertainSpeechResources = mutableListOf<Any>()
        @Volatile private var speechRoutingUncertain = false
    }

    /** No old engine is closed before all candidates pass real native load + decode/synthesis.
     * Startup cannot promote an unactivated stage. Explicit Offline Languages activation can.
     * Durable routing and preference publication is one commit, followed synchronously by adoption.
     */
    suspend fun reinitForLanguage(@Suppress("UNUSED_PARAMETER") modelBaseDir: String,
        lang: String? = null, activateStaged: Boolean = false,
        checkAuthority: () -> Unit = {}): Pair<Result<Unit>, Result<Unit>> =
        languageOwner.run { checkLifecycle ->
            val checkOwner = { checkLifecycle(); checkAuthority(); check(AgentRuntimeGate.isEnabled()) { "Agent disabled" }; SpeechNativeSafety.requireSafe() }
            var candidateStt: SherpaSttEngine? = null
            var candidateTts: SherpaTtsEngine? = null
            var adopted = false
            val reinitJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            val pause = SpeechPauseLease({ t, l -> VoiceService.claimPassivePause(t, l) }, VoiceService::yieldPassiveCapture,
                processMicrophoneLease::acquire, { processMicrophoneLease.release(it, true, true) }, VoiceService::releasePassivePause,
                alive = { reinitJob == null || reinitJob.isActive })
            var switching = false
            fun closeStt(engine: SherpaSttEngine) {
                val ack = engine.releaseChecked(); SpeechNativeSafety.closed(engine, ack)
                if (!ack) uncertainSpeechResources += engine
            }
            fun closeTts(engine: SherpaTtsEngine) {
                val ack = engine.releaseChecked(); SpeechNativeSafety.closed(engine, ack)
                if (!ack) uncertainSpeechResources += engine
            }
            try {
                check(!closed.get() && !speechRoutingUncertain && uncertainSpeechResources.isEmpty()) { "Speech runtime closed/quarantined" }
                checkOwner()
                synchronized(audioAdmission) {
                    check(!languageChanging && captureOwnership.current() == null && !isSpeechBusy()) { "Foreground speech/capture busy" }
                    languageChanging = true
                    switching = true
                }
                pause.acquire()
                checkOwner()
                // Resolve default AFTER acquiring owner so a queued startup cannot restore stale language.
                val language = VoiceLanguage.normalize(lang ?: currentLanguage())
                val manager = com.unoone.agent.modelmanager.ModelManager(context)
                val ttsId = if (language == "hi") "sherpa-tts-hin" else "sherpa-tts-en"
                // 2026-12-19 owner cure: the spoken language selects the recognizer. English uses the
                // streaming English transducer (the omnilingual model was scripting English commands
                // as Tamil glyphs); Indian languages keep the omnilingual CTC for code-switched speech.
                // Fallback: without an installed English bundle, the omnilingual model still loads.
                val wantsEnglishTransducer = language == "en"
                val ids = mutableListOf("sherpa-asr-indic", ttsId)
                if (language == "en") ids += "sherpa-asr-en"
                // Optional stages are NOT silently added to the reviewed dependency graph.
                val candidates = ids.map { manager.speechCandidate(it, activateStaged) }
                val sttCandidateId = if (wantsEnglishTransducer &&
                    candidates.any { it.descriptor.id == "sherpa-asr-en" }) "sherpa-asr-en" else "sherpa-asr-indic"
                val asr = if (sttCandidateId == "sherpa-asr-en") VoiceLanguage.asrSpec("en")
                          else VoiceLanguage.asrSpec(null)
                val sttRoot = candidates.first { it.descriptor.id == sttCandidateId }.root.absolutePath
                val ttsRoot = candidates.first { it.descriptor.id == ttsId }.root.absolutePath
                val desiredSttKey = sttKey(sttRoot, asr.mode, asr.language)
                val allocating = candidates.filter { c -> when (c.descriptor.id) {
                    sttCandidateId -> sttEngine == null || activeSttKey != desiredSttKey
                    ttsId -> ttsEngine == null || activeTtsKey != ttsRoot
                    else -> true
                } }
                // One byte permits a no-allocation readiness transaction through the same live gate.
                val budget = allocating.fold(0L) { n, c -> Math.addExact(n, requireNotNull(c.descriptor.speechWorkingSetEstimateBytes)) }.coerceAtLeast(1L)
                val resident = SpeechNativeSafety.residentBytes()
                var allocated = 0L
                fun checkAdmission() {
                    checkOwner()
                    val denial = manager.beforeSpeechLoad(ids, activateStaged, resident, budget, (budget - allocated).coerceAtLeast(0))
                    check(denial == null) { "Speech admission: $denial" }
                }
                checkAdmission()
                checkOwner()
                if (sttEngine == null || activeSttKey != desiredSttKey) {
                    val engine = SherpaSttEngine(context, sttRoot, asr.mode, asr.language)
                    checkAdmission()
                    candidateStt = engine // own cleanup before entering blocking JNI
                    check(com.unoone.agent.voice.stt.SpeechModelIntegrity.withCandidate(java.io.File(
                        sttRoot), ::checkAdmission) { engine.initialize() } is Result.Success) { "STT native initialization failed" }
                    checkOwner()
                    allocated += candidates.first { it.descriptor.id == sttCandidateId }.descriptor.speechWorkingSetEstimateBytes!!
                    // Native decode smoke, not an accuracy/recognition qualification claim.
                    check(engine.transcribe(ByteArray(32000)) is Result.Success) { "STT native decode smoke failed" }
                }
                if (ttsEngine == null || activeTtsKey != ttsRoot) {
                    val engine = SherpaTtsEngine(context, ttsRoot)
                    checkAdmission()
                    candidateTts = engine
                    check(com.unoone.agent.voice.stt.SpeechModelIntegrity.withCandidate(java.io.File(
                        ttsRoot), ::checkAdmission) { engine.initialize() } is Result.Success) { "TTS native initialization failed" }
                    checkOwner()
                    allocated += candidates.first { it.descriptor.id == ttsId }.descriptor.speechWorkingSetEstimateBytes!!
                    val smoke = engine.synthesize(VoiceLanguage.testPhrase(language))
                    check(smoke is Result.Success && smoke.data.sampleRate > 0 &&
                        smoke.data.samples.isNotEmpty() && smoke.data.samples.all { it.isFinite() }) {
                        "TTS native synthesis smoke failed"
                    }
                }
                // Additional required English transducer / optional KWS must also be smoked at
                // their EXACT candidate roots, not authorized by a different resident ASR.
                for (dependency in candidates.filter { it.descriptor.id in setOf("sherpa-asr-en", "sherpa-kws-en") }) {
                    checkOwner()
                    checkAdmission()
                    val wake = com.unoone.agent.voice.stt.KeywordSpotterEngine(context,
                        dependency.root.absolutePath, context.cacheDir.absolutePath)
                    try {
                        check(com.unoone.agent.voice.stt.SpeechModelIntegrity.withCandidate(dependency.root, ::checkAdmission) {
                            wake.initialize(WakePhrases.KWS_ENTRIES)
                        } is Result.Success) { "Wake native initialization failed" }
                        checkOwner()
                        check(wake.smokeDecode()) { "Wake native decode smoke failed" }
                    } finally {
                        if (!wake.releaseChecked()) uncertainSpeechResources += wake
                    }
                    check(uncertainSpeechResources.isEmpty()) { "Wake close unacknowledged; activation refused" }
                }
                checkOwner()
                checkAdmission()
                check(!closed.get() && pause.isHeld && captureOwnership.current() == null && !isSpeechBusy()) { "Speech ownership changed; retry" }
                // Commit rehashes potentially large payloads. Reprobe after that work and again
                // at its publication boundary, not only before entering the verifier.
                check(manager.commitSpeechSelection(language, candidates, ::checkAdmission)) { "Speech selection commit failed" }
                // Commit linearization: no suspension / cancellation check between preference and adoption.
                val oldStt = sttEngine
                val oldTts = ttsEngine
                candidateStt?.let { sttEngine = it; activeSttKey = desiredSttKey; SpeechNativeSafety.adopt(it, candidates.first { c -> c.descriptor.id == "sherpa-asr-indic" }.descriptor.speechWorkingSetEstimateBytes!!) }
                candidateTts?.let { ttsEngine = it; activeTtsKey = ttsRoot; SpeechNativeSafety.adopt(it, candidates.first { c -> c.descriptor.id == ttsId }.descriptor.speechWorkingSetEstimateBytes!!) }
                useAndroidStt = false
                sttState = VoiceRuntimeState.SHERPA
                ttsState = VoiceRuntimeState.SHERPA
                adopted = true
                if (candidateStt != null) oldStt?.let(::closeStt)
                if (candidateTts != null) oldTts?.let(::closeTts)
                // This synchronous notification also happens if the caller is cancelled on IO return.
                runCatching { VoiceService.reinitLanguage(context) }
                if (SpeechNativeSafety.isSafe()) Result.Success(Unit) to Result.Success(Unit)
                else Result.Error("Language committed; native close uncertain, speech quarantined until restart") to
                    Result.Error("Language committed; native close uncertain, speech quarantined until restart")
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
              catch (failure: com.unoone.agent.modelmanager.ModelManager.SpeechSelectionIndeterminate) {
                speechRoutingUncertain = true
                SpeechNativeSafety.quarantineRouting()
                sttState = VoiceRuntimeState.UNAVAILABLE
                ttsState = VoiceRuntimeState.UNAVAILABLE
                Result.Error(failure.message ?: "Speech routing uncertain") to Result.Error(failure.message ?: "Speech routing uncertain")
            } catch (failure: Exception) {
                Result.Error("Offline language unchanged: ${failure.message}") to
                    Result.Error("Offline language unchanged: ${failure.message}")
            } finally {
                if (!adopted) {
                    candidateStt?.let(::closeStt)
                    candidateTts?.let(::closeTts)
                }
                if (switching) synchronized(audioAdmission) { languageChanging = false }
                // Restore ordinary wake-qualified Stop monitoring after BOTH success and failure.
                pause.close()
            }
        }

    /** The currently selected voice language from SharedPreferences (normalized, default English). */
    fun currentLanguage(): String =
        VoiceLanguage.normalize(
            context.getSharedPreferences(VoiceLanguage.PREF_NAME, android.content.Context.MODE_PRIVATE)
                .getString(VoiceLanguage.PREF_KEY, VoiceLanguage.DEFAULT)
        )

    private fun callActive(): Boolean {
        val mode = context.getSystemService(android.media.AudioManager::class.java)?.mode ?: return true
        return mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_IN_COMMUNICATION
    }

    fun startRecording(context: Context, scope: CoroutineScope, trace: LatencyToken? = null): Result<Unit> {
        return when (val result = startCapture(context, scope, trace)) {
            is Result.Error -> result
            is Result.Success -> { legacyCaptureOwner = result.data; Result.Success(Unit) }
        }
    }

    /** The scope, capture and STT child all end before the calling task releases its slot. */
    suspend fun recordOwned(context: Context, durationMillis: Long): Result<String> = coroutineScope {
        val start = startForegroundCapture(context, this)
        if (start is Result.Error) return@coroutineScope start
        val handle = (start as Result.Success).data
        try {
            delay(durationMillis)
            stopAndTranscribe(handle)
        } finally {
            handle.revoked.set(true)
            drainCapture(handle)
        }
    }

    private fun startRecordingNative(context: Context, scope: CoroutineScope, inputLocale: String?): Result<Unit> = synchronized(audioAdmission) {
        if (closed.get() || speechRoutingUncertain || languageChanging || !SpeechNativeSafety.isSafe()) return Result.Error("Voice module is shut down or routing is uncertain")
        if (isSpeechBusy()) return Result.Error("Speech is still completing; retry microphone when ready")
        if (callActive()) return Result.Error("Voice capture unavailable during a call")
        if (!AgentRuntimeGate.isEnabled()) {
            return Result.Error("UnoOne is disabled. Enable it before using the microphone.")
        }
        if (!isRecordingFlag.compareAndSet(false, true)) return Result.Error("Microphone busy; retry")

        // Sherpa path (offline): record PCM, transcribe on stop.
        // Emergency on-device Android path: the recognizer records its own audio; we drive it via async.
        // 2026-11-15 owner cure: with NO offline ASR installed and the old hard opt-in false,
        // every Listen tap refused and the caller only logged it — the chip looked dead. The
        // persisted policy (default ON, honest announced engage) opens the emergency path here;
        // the refusal text now only appears when the user explicitly turned the fallback off.
        val systemRecognizerUsed = inputLocale != null ||
            (sttEngine == null && SystemSttFallbackPolicy.enabled(context))
        return if (systemRecognizerUsed) {
            val engine = androidStt ?: AndroidSttEngine(context).also { androidStt = it }
            val initResult = engine.initialize()
            if (initResult is Result.Error) {
                isRecordingFlag.set(false)
                return initResult
            }

            activeSttJob.set(scope.async(Dispatchers.Main) {
                engine.transcribeOnce(
                    locale = Locale.forLanguageTag(inputLocale ?: VoiceLanguage.localeTag(currentLanguage())),
                    onAmplitude = ::dispatchAmplitude
                )
            })
            Result.Success(Unit)
        } else {
            // Sherpa offline path. If the Sherpa engine isn't initialized and the emergency Android
            // fallback is disabled, refuse to record — otherwise stopAndTranscribe would NPE on
            // sttEngine!! and silently recording with no way to transcribe wastes the capture.
            if (sttEngine == null) {
                isRecordingFlag.set(false)
                return Result.Error("Offline STT model not installed. Install the Sherpa ASR model or enable the system fallback in Settings.")
            }
            if (!recorder.hasPermission(context)) {
                isRecordingFlag.set(false)
                return Result.Error("Microphone permission not granted")
            }
            val result = recorder.start(context)
            if (result is Result.Error) {
                isRecordingFlag.set(false)
            }
            result
        }
    }

    suspend fun stopAndTranscribe(trace: LatencyToken? = null): Result<String> {
        val handle = legacyCaptureOwner ?: return Result.Error("No legacy capture")
        return stopAndTranscribe(handle, trace)
    }

    private suspend fun stopAndTranscribeOwned(owner: CaptureHandle, trace: LatencyToken? = null): Result<String> {
        var job: Deferred<Result<String>>? = null
        var pcm = ByteArray(0)
        var engine: SherpaSttEngine? = null
        val admitted = withContext(Dispatchers.IO) { captureOwnership.matching(owner) {
            if (!isRecordingFlag.getAndSet(false)) false
            else {
                engine = sttEngine
                job = activeSttJob.get()
                if (job != null) androidStt?.stopListening()
                else pcm = recorder.stop()
                true
            }
        } == true }
        VoiceLatency.recorder.mark(trace, LatencyStage.RECORDER_STOP)
        if (!admitted) return Result.Error("No matching active voice capture session")
        if (callActive()) return Result.Error("Voice capture discarded during call")
        VoiceAgentRuntime.transition(VoiceAgentState.PROCESSING, "transcribing final utterance")
        val res = if (job != null) job!!.await() else withContext(Dispatchers.IO) {
            val decoder = engine ?: return@withContext Result.Error("Offline STT model not installed")
            if (pcm.isEmpty()) return@withContext Result.Error("No audio captured")
            val started = android.os.SystemClock.elapsedRealtime()
            decoder.transcribe(pcm, trace).also {
                com.unoone.agent.observability.Diagnostics.recordSttLatency(android.os.SystemClock.elapsedRealtime() - started)
            }
        }
        if (callActive()) return Result.Error("Voice capture discarded during call")
        // 2026-11-15 owner cure: the on-device system path (job != null) has no decoder
        // confidence; forcing 0 falsely armed the "repeat that" prompt on every good capture.
        lastSttConfidence = if (res is Result.Success && res.data.isNotBlank()) {
            if (job != null) 1f else engine?.lastConfidence ?: 1f
        } else 0f
        return res
    }

    /**
     * Honest UI notice lane: true exactly when the next Listen will use the on-device system
     * recognizer because no offline ASR engine is resident. Drives the spoken/visible notice
     * so the non-offline engage is never silent.
     */
    fun systemSttFallbackEngaged(): Boolean {
        try {
            return sttEngine == null && SystemSttFallbackPolicy.enabled(context)
        } catch (_: Exception) { return false }
    }

    /**
     * Decode PCM captured by the background wake service through this application-owned Sherpa
     * engine. VoiceService no longer constructs a second full STT model.
     */
    suspend fun transcribePcm(pcmData: ByteArray, trace: LatencyToken? = null): Result<String> = withContext(Dispatchers.IO) {
        if (closed.get() || speechRoutingUncertain || languageChanging || !SpeechNativeSafety.isSafe()) return@withContext Result.Error("Voice module is shut down or routing is uncertain")
        if (callActive()) return@withContext Result.Error("Voice capture unavailable during call")
        if (pcmData.isEmpty()) return@withContext Result.Error("No audio captured")
        val engine = sttEngine
            ?: return@withContext Result.Error("Offline STT model not installed")
        val result = engine.transcribe(pcmData, trace)
        if (callActive()) return@withContext Result.Error("Voice capture discarded during call")
        lastSttConfidence = if (result is Result.Success) engine.lastConfidence else 0f
        result
    }

    fun stopRecording(): ByteArray {
        (captureOwnership.current() as? CaptureHandle)?.let { discardCapture(it) }
        return ByteArray(0)
    }

    private fun stopRecordingNative(): ByteArray {
        isRecordingFlag.set(false)
        // Cancel the active STT job to prevent orphaned coroutines
        activeSttJob.get()?.cancel()
        return recorder.stop()
    }

    /**
     * Speak text. Uses Sherpa offline TTS when available; otherwise the emergency Android TTS.
     */
    fun speak(
        text: String,
        languageCode: String = VoiceLanguage.localeTag(currentLanguage())
    ): Result<Unit> {
        val queuedGeneration = speechGeneration.capture()
        synchronized(audioAdmission) {
            if (!AgentRuntimeGate.isEnabled()) return Result.Error("UnoOne is disabled")
            if (languageChanging || !SpeechNativeSafety.isSafe() || isRecording()) return Result.Error("Audio lifecycle unavailable; speech refused")
            speechInFlight.incrementAndGet()
        }
        cleanupScope.launch {
            try { if (speechGeneration.current(queuedGeneration)) speakAtGeneration(text, languageCode, null, queuedGeneration) }
            finally { speechInFlight.decrementAndGet() }
        }
        return Result.Success(Unit)
    }

    /** Speaks and suspends until playback completes, preventing hands-free self-capture. */
    suspend fun speakAwait(
        text: String,
        languageCode: String = VoiceLanguage.localeTag(currentLanguage()),
        trace: LatencyToken? = null
    ): Result<Unit> = speakAtGeneration(text, languageCode, trace, speechGeneration.capture())

    private suspend fun speakAtGeneration(text: String, languageCode: String, trace: LatencyToken?, expectedSpeechGeneration: Long): Result<Unit> {
        if (closed.get() || speechRoutingUncertain) return Result.Error("Speech routing uncertain; restart/repair required")
        if (!speechGeneration.current(expectedSpeechGeneration)) return Result.Error("Speech stopped")
        if (!AgentRuntimeGate.isEnabled()) return Result.Error("UnoOne is disabled")
        val ownedTrace = trace ?: kotlinx.coroutines.currentCoroutineContext()[CurrentLatencyContext]?.token
        synchronized(audioAdmission) {
            if (languageChanging || !SpeechNativeSafety.isSafe() || isRecording()) return Result.Error("Audio lifecycle unavailable; speech refused")
            speechInFlight.incrementAndGet()
        }
        VoiceLatency.recorder.mark(ownedTrace, LatencyStage.TTS_REQUEST)
        val speechOwner = VoiceService.acquireAgentSpeech()
        VoiceAgentRuntime.transition(VoiceAgentState.SPEAKING, "playing local response")
        return try {
            if (!speechGeneration.current(expectedSpeechGeneration)) return Result.Error("Speech stopped")
            val engine = ttsEngine
            val chunks = SpeechChunker.split(text)
            val allowed = {
                speechGeneration.current(expectedSpeechGeneration) && AgentRuntimeGate.isEnabled() &&
                    !closed.get() && !callActive() && SpeechNativeSafety.isSafe()
            }
            val result = if (engine != null && engine.isInitialized()) {
                speechGeneration.session(expectedSpeechGeneration) {
                    engine.speakChunksAwait(chunks, ownedTrace, allowed)
                }
            } else {
                speechGeneration.play(expectedSpeechGeneration, chunks) { chunk ->
                    if (!allowed()) Result.Error("Speech unavailable")
                    else ttsPlayer.speakAwait(chunk, languageCode, allowed = allowed)
                }
            }
            // Keep recognition gated briefly while speaker echo decays.
            delay(220L)
            if (result is Result.Success) VoiceLatency.recorder.mark(ownedTrace, LatencyStage.NEXT_CAPTURE_AVAILABLE)
            result
        } finally {
            VoiceService.endAgentSpeech(speechOwner)
            speechInFlight.decrementAndGet()
        }
    }

    fun stopSpeaking() {
        speechGeneration.stop()
        ttsEngine?.stop()
        ttsPlayer.stop()
    }

    /** Includes pre-handle cue/admission and retained native drain, but not passive PCM ownership. */
    fun isForegroundCaptureIdle(): Boolean = PassiveMonitoringPolicy.foregroundIdle(
        VoiceService.isForegroundCaptureClaimed(), captureOwnership.current() != null)

    fun isCaptureIdle(): Boolean = captureOwnership.current() == null && processMicrophoneLease.isIdle()

    fun isRecording(): Boolean = isRecordingFlag.get()

    fun isSttInitialized(): Boolean = SpeechNativeSafety.isSafe() && !speechRoutingUncertain && sttEngine?.isInitialized() == true

    private val setupPresence = SpeechPresenceCache()

    /**
     * 2026-12-12 owner defect (the "voice not set up" card reappearing every launch): engine
     * warm-up after app start is NOT missing setup. READY = engine live; LOADING = models are
     * installed and the engine is starting (or safety-pending) — never show the setup card;
     * MISSING = models absent — the one-tap setup is the right action.
     */
    fun sttSetupState(): String {
        if (isSttInitialized()) return "READY"
        if (sttEngine != null) return "LOADING"
        val present = setupPresence.read(com.unoone.agent.modelmanager.ModelManager.speechInventoryRevision) {
            val root = com.unoone.agent.modelmanager.ModelManager(context).resolvedSpeechFolder("sherpa-asr-indic")
            root != null && root.isDirectory && root.listFiles()?.isNotEmpty() == true
        }
        return if (present) "LOADING" else "MISSING"
    }

    fun isTtsInitialized(): Boolean = SpeechNativeSafety.isSafe() && !speechRoutingUncertain && ttsEngine?.isInitialized() == true

    /** Main-safe shutdown: admission closes and authority revokes before asynchronous drain. */
    fun release() { releaseAsync() }

    fun releaseAsync(): kotlinx.coroutines.Job {
        val owner = captureOwnership.shutdown() as? CaptureHandle
        globalStopRegistration.close()
        return cleanupScope.launch {
            if (owner != null) {
                captureOwnership.matching(owner) { activeSttJob.get()?.cancel() }
                drainCapture(owner)
            }
            // A failed native ACK quarantines this module rather than destroying resources in use.
            if (captureOwnership.current() != null) return@launch
            languageOwner.close {
                sttEngine?.let { val ack = it.releaseChecked(); SpeechNativeSafety.closed(it, ack); if (!ack) uncertainSpeechResources += it }
                ttsEngine?.let { val ack = it.releaseChecked(); SpeechNativeSafety.closed(it, ack); if (!ack) uncertainSpeechResources += it }
                sttEngine = null
                ttsEngine = null
                activeSttKey = ""
                activeTtsKey = ""
                sttState = VoiceRuntimeState.UNAVAILABLE
                ttsState = VoiceRuntimeState.UNAVAILABLE
            }
            withContext(Dispatchers.Main) {
                androidStt?.release()
                ttsPlayer.release()
            }
        }
    }

    private fun sttKey(modelDir: String, mode: SttMode, language: String): String =
        "$modelDir|$mode|$language"
}
