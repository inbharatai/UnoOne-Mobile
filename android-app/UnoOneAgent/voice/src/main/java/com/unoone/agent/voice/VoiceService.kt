package com.unoone.agent.voice

import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.core.runtime.VoiceAdmissionTicket
import com.unoone.agent.core.voice.VoiceIngress
import com.unoone.agent.core.latency.*
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.unoone.agent.core.model.Result
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.util.Logger
import com.unoone.agent.voice.recorder.AudioRecorder
import com.unoone.agent.voice.stt.KeywordSpotterEngine
import com.unoone.agent.voice.stt.NativeLifecycleGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

class VoiceService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private var engineInitJob: Job? = null
    private var monitoringJob: Job? = null

    @Volatile
    private var enginesInitialized = false

    @Volatile
    private var monitoringStarted = false

    /** Serializes runtime STT/TTS rebuilds so rapid language switches never overlap on the IO pool. */
    private val reinitLock = Mutex()

    private val recorder = AudioRecorder(requestEchoCancellation = true)
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val kwsLifecycle = NativeLifecycleGate<KeywordSpotterEngine>(onUncertain = { SpeechNativeSafety.quarantine(it) }) { it.releaseChecked() }
    private val wakeActivationGate = WakeActivationGate()
    private val speechDetector = AdaptiveSpeechDetector()

    var onWakeWordDetected: (() -> Unit)? = null

    companion object {
        private val passiveHandoff = PassiveCaptureHandoff()
        private val liveService = java.util.concurrent.atomic.AtomicReference<java.lang.ref.WeakReference<VoiceService>?>(null)
        fun claimPassivePause(token: Any, alive: (() -> Boolean)? = null): Boolean = passiveHandoff.claim(token, alive)
        fun isForegroundCaptureClaimed(): Boolean = passiveHandoff.paused()
        suspend fun yieldPassiveCapture(token: Any): Boolean = passiveHandoff.acknowledge(token) {
            val service = liveService.get()?.get()
            if (service == null) processMicrophoneLease.isIdle()
            else kotlinx.coroutines.withTimeoutOrNull(2_000L) { service.haltPassiveCapture() } ?: false
        }
        fun releasePassivePause(token: Any) {
            if (passiveHandoff.release(token)) liveService.get()?.get()?.resumePassiveCapture()
        }
        private const val CHANNEL_ID = "voice_service_channel"
        private const val NOTIFICATION_ID = 1001
        /** One second of 16 kHz mono PCM16; safely exceeds the bundled KWS 45-frame minimum. */
        private const val KWS_SAFE_PCM_BYTES = 16_000 * 2
        const val ACTION_VOICE_COMMAND = "com.unoone.agent.VOICE_COMMAND"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_COMMAND_GENERATION = "command_generation"
        /**
         * Delivered via startService to an already-running service so it rebuilds STT/TTS for the
         * newly-selected voice language without restarting the wake-word loop. Sent by Settings.
         */
        const val ACTION_REINIT_LANG = "com.unoone.agent.REINIT_VOICE_LANG"

        /**
         * Static callback for voice commands. Set by the Application layer
         * to route transcribed commands without cross-module coupling.
         * Replaces the direct UnoOneApplication reference for modularity.
         */
        var voiceCommandCallback: ((String) -> Unit)? = null
        var voiceTicketCallback: ((VoiceAdmissionTicket) -> Unit)? = null
        /** Application supplies scope/review facts; voice never imports the application module. */
        @Volatile var captureMetadataProvider: (() -> VoiceIngress)? = null
        private fun captureTicket(): VoiceAdmissionTicket {
            val ingress = captureMetadataProvider?.invoke() ?: VoiceIngress(
                java.util.UUID.randomUUID().toString(), "", GlobalTaskCancellation.generation,
                SystemClock.elapsedRealtime())
            // Capture authority is frozen even for idle PCM; diagnostics are allocated only at STT admission.
            return WakeCaptureTrace.captured(ingress)
        }
        private fun admitTranscription(capture: VoiceAdmissionTicket): VoiceAdmissionTicket =
            WakeCaptureTrace.admit(capture, GlobalTaskCancellation.generation, VoiceLatency.recorder)

        private fun dispatchVoice(text: String, capture: VoiceAdmissionTicket) {
            if (!capture.isCurrent()) {
                VoiceLatency.recorder.closeCapture(capture.latencyToken, LatencyOutcome.CANCELLED)
                return
            }
            val ticket = capture.copy(text = text)
            VoiceLatency.recorder.mark(ticket.latencyToken, LatencyStage.ADMISSION)
            val callback = voiceTicketCallback
            if (callback != null) {
                callback(ticket)
                // Callback queues Unified.accept asynchronously: transfer before producer finally.
                VoiceLatency.recorder.acceptOwnership(ticket.latencyToken)
            }
            // Bare text carries no authority. In particular it must never approve a later review.
            else if (VoiceControlPolicy.isStop(text)) voiceCommandCallback?.invoke(text)
        }

        /**
         * Eyes-free (WS2): static wake callback. Set by the Application layer to speak the
         * "Yes, I'm listening" cue (via the shared VoiceModule) when the KWS loop fires, without
         * cross-module coupling — mirrors [voiceCommandCallback]. Invoked from the spotting loop
         * off the audio thread so the cue does not block command capture.
         */
        var onWakeWord: (suspend () -> Unit)? = null

        /**
         * Application-owned speech runtime. The service owns continuous capture/KWS only; final
         * PCM decoding and TTS use this shared VoiceModule.
         */
        @Volatile
        var sharedVoiceModuleProvider: (() -> VoiceModule?)? = null

        /**
         * C5: when true, the in-app hands-free session owns the mic — the background KWS loop must
         * release its recorder and skip spotting so the two AudioRecord instances don't contend
         * (the prior "listen is slow/erratic" cause). Set by AgentViewModel when a session starts.
         */
        @Volatile var foregroundSessionActive: Boolean = false

        /**
         * A voice command may be waiting for a safety decision. Keep the wake loop available for
         * the exact follow-up (for example, "Uno confirm") even though the original command still
         * owns the foreground-task slot. Agent speech remains an independent hard stop.
         */
        @Volatile
        var awaitingVoiceConfirmation: Boolean = false

        private val agentSpeechOwners = SpeechReferences()
        private val foregroundTaskOwners = AtomicInteger(0)

        /** Each speaker releases only its own claim on the microphone gate. */
        fun acquireAgentSpeech(): SpeechReferences.Owner = agentSpeechOwners.acquire()

        fun endAgentSpeech(owner: SpeechReferences.Owner) {
            agentSpeechOwners.release(owner)
            VoiceAgentRuntime.playbackFinished()
        }

        fun isAgentSpeaking(): Boolean = agentSpeechOwners.isBusy()

        /**
         * Marks ordinary-command dispatch busy. Native/UI/model work does not own the mic;
         * wake-qualified Stop monitoring remains available unless actual capture or playback
         * policy blocks it. Physical capture uses claimPassivePause/yield/release instead.
         */
        fun beginForegroundTask() {
            foregroundTaskOwners.incrementAndGet()
        }

        fun endForegroundTask() {
            foregroundTaskOwners.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
            liveService.get()?.get()?.resumePassiveCapture()
        }

        fun isForegroundTaskActive(): Boolean = foregroundTaskOwners.get() > 0

        fun clearAudioOwnership() {
            foregroundSessionActive = false
            awaitingVoiceConfirmation = false
            agentSpeechOwners.clear()
            VoiceAgentRuntime.playbackFinished()
            foregroundTaskOwners.set(0)
        }

        fun start(context: Context) {
            if (!AgentRuntimeGate.isEnabled()) return
            // Android 14+ (targetSDK 35) refuses a microphone FGS before RECORD_AUDIO is granted,
            // and a fresh install reaches here during onboarding before the mic prompt exists —
            // startForegroundService() then FATALed in onCreate and made the app "keep stopping".
            // The wake loop already re-checks permission every iteration; a later grant restarts
            // voice through MainActivity resume (a legal visible-UI recovery point).
            if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Logger.i("VoiceService: mic permission not granted; deferring start")
                return
            }
            val intent = Intent(context, VoiceService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            liveService.get()?.get()?.recorder?.closeCapture()
            val intent = Intent(context, VoiceService::class.java)
            context.stopService(intent)
        }

        /** Ask a running VoiceService to rebuild STT/TTS for the current voice language pref. */
        fun reinitLanguage(context: Context) {
            if (!AgentRuntimeGate.isEnabled()) return
            val intent = Intent(context, VoiceService::class.java).setAction(ACTION_REINIT_LANG)
            runCatching { context.startService(intent) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        liveService.set(java.lang.ref.WeakReference(this))
        createNotificationChannel()
        if (!AgentRuntimeGate.isEnabled()) {
            stopSelf()
            return
        }
        // Same contract as companion start(): STICKY restarts can reach onCreate without it.
        // Never promote to a microphone FGS without RECORD_AUDIO — Android 14+ FATALs there.
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Logger.i("VoiceService: RECORD_AUDIO not granted; not starting (resume will recover voice)")
            stopSelf()
            return
        }
        // The promote itself can still be refused (Android 14+ "while-in-use": RECORD_AUDIO is
        // granted, but this process launched with no visible context — MIUI background auto-start
        // and WorkManager restarts both reach here). The previous unguarded call crash-looped the
        // whole app on a Xiaomi 14 (Android 16). A background process cannot legally hold a mic
        // FGS, so degrade honestly and let the next visible MainActivity resume re-start voice.
        val promoted = runCatching {
            // Truth-state (2026-11-16): nothing can hear yet — the engines load after this call.
            startForeground(NOTIFICATION_ID, createNotification(WakeLaneTruth.STARTING))
        }
        if (promoted.isFailure) {
            Logger.w("VoiceService: mic FGS refused from background (${promoted.exceptionOrNull()?.message ?: "unknown"}); voice defers to next visible resume")
            stopSelf()
            return
        }
        VoiceAgentRuntime.transition(VoiceAgentState.INITIALISING, "voice service created")
        Logger.i("VoiceService: Created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 2026-12-22 sticky-restart warm restore: a recreated process holds the mic lane but no
        // brain. The app registers the restore lambda (admission/consent gated); invoke it before
        // any early return so background restarts reload the model without a visible resume.
        com.unoone.agent.core.voice.BrainWarmHook.requestWarmLoad?.invoke()
        if (!AgentRuntimeGate.isEnabled()) {
            if (recorder.isRecording()) recorder.stop()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REINIT_LANG) {
            // Settings already rebuilt the one shared VoiceModule; the service intentionally owns
            // no duplicate STT/TTS runtime.
            Logger.i("VoiceService: shared voice language changed")
            return START_STICKY
        }
        if (intent?.action == ACTION_VOICE_COMMAND) {
            // Eyes-free (WS2): a pre-transcribed command (e.g. from the main-page Listen button or the
            // floating bubble) is injected through the one orchestrator path as a VOICE command —
            // the same route a wake-word + STT transcript takes, so confirmation/narration/safety all
            // apply identically. Declared since launch but previously unhandled.
            val command = intent.getStringExtra(EXTRA_COMMAND)
            // Delivery can be delayed by Android; never attach fresh authority to queued text.
            val capturedGeneration = intent.getLongExtra(EXTRA_COMMAND_GENERATION, Long.MIN_VALUE)
            val injected = injectedTicket(intent, command.orEmpty(), capturedGeneration)
            try {
                if (!command.isNullOrBlank() && (VoiceControlPolicy.isStop(command) || ordinarySpeechAllowed(capturedGeneration))) {
                    Logger.i("VoiceService: received injected voice command")
                    dispatchVoice(command, injected)
                }
            } finally {
                VoiceLatency.recorder.closeCapture(injected.latencyToken,
                    if (injected.isCurrent()) LatencyOutcome.REJECTED else LatencyOutcome.CANCELLED)
            }
            return START_STICKY
        }
        ensureEnginesAndMonitoring()
        return START_STICKY
    }

    /**
     * Initializes native speech models once on the service IO scope. Android invokes
     * [onStartCommand] on the main thread, and doing this work inline previously stalled the whole
     * process for several seconds during a cold offline launch.
     */
    private fun ensureEnginesAndMonitoring() {
        if (!kwsLifecycle.isOpen()) return
        if (enginesInitialized) {
            if (!monitoringStarted) {
                monitoringStarted = true
                startMonitoring()
            }
            return
        }
        if (engineInitJob?.isActive == true) return

        engineInitJob = serviceScope.launch {
            reinitLock.withLock {
                if (!enginesInitialized) {
                    initEngines()
                    if (!isActive || !kwsLifecycle.isOpen()) return@withLock
                    enginesInitialized = true
                }
            }
            if (isActive && kwsLifecycle.isOpen() && !monitoringStarted) {
                monitoringStarted = true
                startMonitoring()
            }
        }
    }

    private suspend fun initEngines() = VoiceModule.withSpeechLifecycle { checkOwner ->
        kwsLifecycle.initialize {
            var candidate: KeywordSpotterEngine? = null
            val manager = com.unoone.agent.modelmanager.ModelManager(applicationContext)
            val id = VoiceLanguage.KWS_ID
            run {
                if (!kwsLifecycle.isOpen() || !serviceJob.isActive || !AgentRuntimeGate.isEnabled() || !SpeechNativeSafety.isSafe()) return@run
                checkOwner()
                val folder = manager.resolvedSpeechFolder(id) ?: return@run
                val estimate = manager.findModel(id)?.speechWorkingSetEstimateBytes ?: return@run
                val resident = SpeechNativeSafety.residentBytes()
                if (manager.beforeSpeechLoad(listOf(id), false, resident, estimate, estimate) != null) return@run
                val checkConstruction = {
                    checkOwner()
                    check(kwsLifecycle.isOpen() && serviceJob.isActive && AgentRuntimeGate.isEnabled())
                    SpeechNativeSafety.requireSafe()
                    check(manager.beforeSpeechLoad(listOf(id), false, resident, estimate, estimate) == null)
                }
                val kws = KeywordSpotterEngine(applicationContext, folder.absolutePath, cacheDir?.absolutePath)
                // Same lexical owner as language candidates: recheck admission after integrity
                // hashing, before native construction. It does not authorize uncommitted stages.
                val initialized = com.unoone.agent.voice.stt.SpeechModelIntegrity.withCandidate(folder, checkConstruction) {
                    kws.initialize(WakePhrases.KWS_ENTRIES)
                }
                if (initialized is Result.Success) {
                    try {
                        checkOwner()
                        check(AgentRuntimeGate.isEnabled() && SpeechNativeSafety.isSafe())
                        check(manager.beforeSpeechLoad(listOf(id), false, SpeechNativeSafety.residentBytes(), estimate, 0) == null)
                        SpeechNativeSafety.adopt(kws, estimate)
                        candidate = kws
                    } catch (failure: Throwable) {
                        if (!kws.releaseChecked()) SpeechNativeSafety.quarantine(kws)
                        throw failure
                    }
                    return@run
                }
                if (!kws.releaseChecked()) { SpeechNativeSafety.quarantine(kws); return@run }
            }
            candidate
        }
        if (!kwsLifecycle.hasResource()) {
            Logger.w("VoiceService: Keyword spotter unavailable or service stopped")
        }
    }

    private val passiveLifecycle = Mutex()
    private suspend fun haltPassiveCapture(): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        passiveLifecycle.withLock {
            monitoringJob?.cancel()
            recorder.stop()
            monitoringJob?.join()
            updateNotification("Foreground task active — use Stop to cancel")
            recorder.isDrainAcknowledged() && processMicrophoneLease.isIdle()
        }
    }
    private fun resumePassiveCapture() {
        serviceScope.launch {
            passiveLifecycle.withLock {
                if (!passiveHandoff.paused() && AgentRuntimeGate.isEnabled() && serviceJob.isActive && SpeechNativeSafety.isSafe()) {
                    monitoringStarted = false
                    ensureEnginesAndMonitoring()
                }
            }
        }
    }

    private fun startMonitoring() {
        if (passiveHandoff.paused() || !SpeechNativeSafety.isSafe()) return
        monitoringJob?.cancel()
        monitoringJob = serviceScope.launch {
            try {
                // An offline recognizer alone never grants wake authority.
                var inventory = com.unoone.agent.modelmanager.ModelManager.speechInventoryRevision
                var waitedMs = 0L
                var shown = WakeLaneTruth.State.STARTING
                while (serviceScope.isActive && AgentRuntimeGate.isEnabled() && SpeechNativeSafety.isSafe() &&
                    (!kwsLifecycle.hasResource() || sharedVoiceModuleProvider?.invoke()?.isSttInitialized() != true)) {
                    val revision = com.unoone.agent.modelmanager.ModelManager.speechInventoryRevision
                    if (revision != inventory && !kwsLifecycle.hasResource()) {
                        inventory = revision
                        initEngines()
                    }
                    val state = WakeLaneTruth.state(recorder.hasPermission(this@VoiceService), kwsLifecycle.hasResource(),
                        sharedVoiceModuleProvider?.invoke()?.isSttInitialized() == true, waitedMs)
                    if (state != shown) {
                        shown = state
                        updateNotification(WakeLaneTruth.text(state))
                        if (state == WakeLaneTruth.State.NO_ENGINE) {
                            VoiceAgentRuntime.recordError("WAKE_ENGINE_MISSING", "no offline voice model installed")
                            VoiceAgentRuntime.transition(VoiceAgentState.ERROR_RECOVERY, "no speech engine; not listening")
                        }
                    }
                    delay(500)
                    waitedMs += 500
                }
                if (isActive && kwsLifecycle.isOpen() && AgentRuntimeGate.isEnabled() && SpeechNativeSafety.isSafe()) startKeywordSpottingLoop()
                // The wait ended without a wake loop (engine closed or unsafe): never leave "Starting" up.
                else if (isActive) updateNotification(WakeLaneTruth.NO_ENGINE)
            } catch (e: Exception) {
                Logger.e("VoiceService: Monitoring failed", e)
                runCatching { updateNotification(WakeLaneTruth.STOPPED) }
            } finally {
                monitoringStarted = false
            }
        }
    }

    private suspend fun spotKeyword(buffer: PcmChunkAccumulator, pcm: ByteArray): Boolean {
        buffer.add(pcm)
        if (buffer.size < KWS_SAFE_PCM_BYTES) return false
        val safe = buffer.toByteArray()
        buffer.clear()
        return !kwsLifecycle.use { it.processChunk(safe) }.isNullOrBlank()
    }

    private suspend fun finishWakeCommand(
        window: WakeCommandWindow, decoded: String, captureGeneration: Long, commandCapture: VoiceAdmissionTicket
    ) {
        // Consume before matching or dispatch, including false positives and empty payloads.
        val captureIncludesWakePhrase = window.includesWake
        val transcriptData = window.finish(decoded)
        if (transcriptData.isNotBlank()) {
            val match = if (captureIncludesWakePhrase) {
                UtteranceCompletionPolicy.confirmWake(transcriptData)
            } else {
                null
            }
            if (captureIncludesWakePhrase && match == null) {
                Logger.i("VoiceService: ignored keyword false positive")
                VoiceAgentRuntime.transition(
                    VoiceAgentState.WAKE_LISTENING,
                    "wake transcript not confirmed"
                )
                updateNotification("UnoOne is listening")
                return
            }
            if (match != null) {
                VoiceAgentRuntime.recordWake(transcriptData, match)
                onWakeWordDetected?.invoke()
            }
            val command = match?.command ?: WakePhrases.stripFromCommand(transcriptData)
            if (command.isBlank()) {
                Logger.i("VoiceService: Wake phrase detected but no command followed")
                if (captureIncludesWakePhrase) {
                    if (recorder.isRecording()) recorder.stop()
                    if (!ordinarySpeechAllowed(captureGeneration)) return
                    onWakeWord?.invoke()
                    if (!ordinarySpeechAllowed(captureGeneration)) return
                    window.begin()
                    VoiceAgentRuntime.transition(
                        VoiceAgentState.COMMAND_LISTENING,
                        "wake-only utterance"
                    )
                    updateNotification("Listening for command...")
                } else {
                    VoiceAgentRuntime.transition(
                        VoiceAgentState.WAKE_LISTENING,
                        "empty command"
                    )
                    updateNotification("UnoOne is listening")
                }
                return
            }
            if (!UtteranceCompletionPolicy.reliable(command, 1f)) {
                updateNotification(WakeLaneTruth.LISTENING)
                return
            }
            Logger.i("VoiceService: received wake command")
            // SECURITY: Use static callback instead of broadcast Intent.
            // sendBroadcast() is visible in system logs even with setPackage(),
            // exposing the user's transcribed speech. The callback is set by the
            // Application layer, keeping commands in-process only.
            dispatchVoice(command, commandCapture)
            VoiceAgentRuntime.transition(
                VoiceAgentState.PROCESSING,
                "voice command routed"
            )
        } else {
            val language = sharedVoiceModuleProvider?.invoke()?.currentLanguage()
                ?: VoiceLanguage.DEFAULT
            VoiceAgentRuntime.recordError("STT_UNCLEAR", "retry wake listening")
            runCatching {
                if (ordinarySpeechAllowed(captureGeneration)) sharedVoiceModuleProvider?.invoke()?.speakAwait(
                    VoiceLanguage.retryCue(language)
                )
            }
            VoiceAgentRuntime.transition(
                VoiceAgentState.WAKE_LISTENING,
                "empty or failed command recognition"
            )
        }

        updateNotification("UnoOne is listening")
    }

    private suspend fun startKeywordSpottingLoop() {
        // The bundled Zipformer keyword model requires at least 45 feature frames per call.
        // A 250 ms PCM chunk produces only ~19 frames and sherpa-onnx aborts natively instead of
        // returning an error (`features.cc: 0 + 45 > 19`). Keep each KWS call at 500 ms or longer.
        val chunkSizeMs = 500L

        var micPermissionNoticeShown = false
        var resumePending = false
        val window = WakeCommandWindow()
        val commandAudio = window.audio
        val passiveWakeAudio = PcmChunkAccumulator(maxBytes = 16_000 * 2 * 8)
        // readChunk() is deliberately non-blocking and its first return after AudioRecord.start()
        // can be much shorter than the loop delay. Never pass that short startup buffer to Sherpa:
        // the native KWS decoder aborts the process when it receives fewer than 45 feature frames.
        val kwsAudio = PcmChunkAccumulator(maxBytes = KWS_SAFE_PCM_BYTES * 2)
        var passiveSpeechActive = false
        var passiveSilenceChunks = 0
        var pausedForCall = false
        var previousStopOnly = false
        val stopAudio = PcmChunkAccumulator(maxBytes = 16_000 * 2 * 3)
        var stopSilence = 0
        var stopBufferHadPlayback = false
        var captureGeneration = GlobalTaskCancellation.generation
        var pendingCapture = captureTicket()
        var passiveCapture = pendingCapture
        var commandCapture = pendingCapture
        var stopCapture = pendingCapture

        // 0C-7: Keep recorder running continuously instead of start/stop every second.
        // Start recording ONCE and use readChunk() to drain accumulated audio incrementally.
        if (
            SpeechNativeSafety.isSafe() && !VoiceCapturePolicy.isCallAudioActive(audioManager.mode) &&
            !foregroundSessionActive && !passiveHandoff.paused() &&
            !recorder.isRecording() &&
            recorder.hasPermission(this@VoiceService)
        ) {
            pendingCapture = captureTicket()
            val startResult = recorder.start(this@VoiceService)
            if (startResult is Result.Error) {
                Logger.e("VoiceService: Cannot start recorder: ${startResult.message}")
                VoiceAgentRuntime.recordError("MIC_START_FAILED", startResult.message)
                VoiceAgentRuntime.transition(VoiceAgentState.ERROR_RECOVERY, "microphone start failed")
                return
            }
            VoiceAgentRuntime.transition(VoiceAgentState.WAKE_LISTENING, "offline wake loop active")
            // Only now — an engine exists AND the recorder really started — may it say "Listening".
            updateNotification(WakeLaneTruth.LISTENING)
        }

        while (serviceScope.isActive && AgentRuntimeGate.isEnabled()) {
            if (!SpeechNativeSafety.isSafe()) {
                recorder.revokeCapture()
                recorder.stop()
                return
            }
            var iterationTrace: LatencyToken? = null
            var iterationOutcome = LatencyOutcome.REJECTED
            try {
                // Invalidate ALL retained PCM, including AudioRecord's pending chunk, before KWS/ASR.
                if (captureGeneration != GlobalTaskCancellation.generation) {
                    if (recorder.isRecording()) recorder.stop()
                    stopAudio.clear(); passiveWakeAudio.clear(); kwsAudio.clear()
                    stopSilence = 0; passiveSilenceChunks = 0
                    passiveSpeechActive = false; window.reset()
                    stopBufferHadPlayback = false
                    speechDetector.reset()
                    captureGeneration = GlobalTaskCancellation.generation
                    continue
                }
                // Never capture a cellular or VoIP call. Besides being a privacy boundary, call
                // audio was repeatedly decoded as wake speech and caused stale/garbled commands.
                if (VoiceCapturePolicy.isCallAudioActive(audioManager.mode)) {
                    if (recorder.isRecording()) recorder.stop()
                    stopAudio.clear()
                    stopSilence = 0
                    passiveWakeAudio.clear()
                    kwsAudio.clear()
                    passiveSpeechActive = false
                    passiveSilenceChunks = 0
                    window.reset()
                    speechDetector.reset()
                    if (!pausedForCall) {
                        pausedForCall = true
                        Logger.i("VoiceService: microphone paused while call audio is active")
                        updateNotification("Paused while a phone or voice call is active")
                        VoiceAgentRuntime.transition(VoiceAgentState.PAUSED, "call audio active")
                    }
                    delay(500)
                    continue
                } else if (pausedForCall) {
                    pausedForCall = false
                    Logger.i("VoiceService: call ended; local wake listening resumed")
                    updateNotification(WakeLaneTruth.resumeText(recorder.hasPermission(this@VoiceService), recorder.isRecording(),
                        kwsLifecycle.hasResource() && sharedVoiceModuleProvider?.invoke()?.isSttInitialized() == true))
                    micPermissionNoticeShown = !recorder.hasPermission(this@VoiceService)
                    resumePending = true
                    VoiceAgentRuntime.transition(VoiceAgentState.WAKE_LISTENING, "call ended")
                }

                // Exactly one audio owner at a time. Release and discard buffered state while an
                // in-app recording owns the microphone. TTS gets only the gated AEC stop path below.
                // Owner-cure (2026-12-19): a claimant that died without releasing its pause must
                // never hold the mic hostage — reap it and resume listening automatically.
                if (passiveHandoff.paused() && passiveHandoff.reapIfDead()) {
                    Logger.i("VoiceService: reaped a dead pause claimant; wake listening auto-resumes")
                    VoiceAgentRuntime.transition(VoiceAgentState.WAKE_LISTENING, "dead pause claimant reaped")
                    resumePending = true
                    micPermissionNoticeShown = !recorder.hasPermission(this@VoiceService)
                    updateNotification(WakeLaneTruth.resumeText(recorder.hasPermission(this@VoiceService), false,
                        kwsLifecycle.hasResource() && sharedVoiceModuleProvider?.invoke()?.isSttInitialized() == true))
                    continue
                }
                if (
                    foregroundSessionActive || passiveHandoff.paused()
                ) {
                    if (recorder.isRecording()) recorder.stop()
                    stopAudio.clear()
                    stopSilence = 0
                    passiveWakeAudio.clear()
                    kwsAudio.clear()
                    passiveSpeechActive = false
                    passiveSilenceChunks = 0
                    window.reset()
                    speechDetector.reset()
                    delay(100)
                    continue
                }

                if (!recorder.hasPermission(this@VoiceService)) {
                    window.reset()
                    stopAudio.clear(); passiveWakeAudio.clear(); kwsAudio.clear()
                    passiveSpeechActive = false; passiveSilenceChunks = 0; stopSilence = 0
                    if (!micPermissionNoticeShown) { micPermissionNoticeShown = true; updateNotification(WakeLaneTruth.NO_MIC) }
                    delay(1000)
                    continue
                }
                // Permission is back: say "Listening" only once the recorder is really running (below).
                if (micPermissionNoticeShown) { micPermissionNoticeShown = false; resumePending = true; updateNotification(WakeLaneTruth.STARTING) }

                // If recorder stopped (e.g., after command capture), restart it
                if (!recorder.isRecording()) {
                    // 2026-12-12 owner-device defect: restarting the recorder while the agent is
                    // speaking and gated echo capture is unavailable grabs communication-mode audio
                    // focus mid-speech, killing TTS seconds into the answer, and then cycles
                    // stop/restart until speech ends. While the agent speaks and gated capture
                    // stays disallowed, leave the mic DOWN and wait for the speech to finish.
                    // A recorder failure must not splice two captures. Only a freshly
                    // prompted, empty command window may straddle a deliberate mic restart.
                    if (commandAudio.size > 0 || window.rolling) window.reset()
                    stopAudio.clear(); passiveWakeAudio.clear(); kwsAudio.clear()
                    passiveSpeechActive = false; passiveSilenceChunks = 0; stopSilence = 0
                    if (isAgentSpeaking() && !emergencyCaptureAllowed()) {
                        window.reset()
                        if (!resumePending) {
                            resumePending = true
                            updateNotification("Speech barge-in unsupported — use UI Stop")
                        }
                        delay(500)
                        continue
                    }
                    pendingCapture = captureTicket()
                    val startResult = recorder.start(this@VoiceService)
                    if (startResult is Result.Error) {
                        window.reset()
                        // The microphone could not be reopened (another app may hold it): do not keep saying "Listening".
                        if (!resumePending) { resumePending = true; updateNotification(WakeLaneTruth.STARTING) }
                        delay(500)
                        continue
                    }
                    resumePending = true
                }
                if (resumePending && recorder.isRecording()) {
                    resumePending = false
                    updateNotification(if (window.active) "Listening for command..." else WakeLaneTruth.LISTENING)
                }

                if (isAgentSpeaking() && !emergencyCaptureAllowed()) {
                    recorder.stop()
                    stopAudio.clear()
                    passiveWakeAudio.clear()
                    kwsAudio.clear()
                    window.reset()
                    updateNotification("Speech barge-in unsupported — use UI Stop")
                    delay(500)
                    continue
                }

                // Only poll faster after wake. Native KWS retains its full safe byte minimum.
                delay(if (window.active) window.nextPollMs() else chunkSizeMs)

                // Read accumulated chunk without stopping the recorder
                if (captureGeneration != GlobalTaskCancellation.generation || passiveHandoff.paused()) continue
                // Metadata owns the interval BEFORE drain, including residual PCM accumulated
                // during a previous decode. Never stamp that residual with the later review.
                val chunkCapture = pendingCapture
                pendingCapture = captureTicket()
                val pcmData = recorder.readChunk()
                if (pcmData.isEmpty()) {
                    continue
                }

                // Recheck after the capture delay: never decode agent playback or call audio.
                if (!emergencyCaptureAllowed()) {
                    recorder.stop()
                    stopAudio.clear()
                    passiveWakeAudio.clear()
                    window.reset()
                    kwsAudio.clear()
                    passiveSpeechActive = false
                    passiveSilenceChunks = 0
                    continue
                }
                val speakingDuringCapture = isAgentSpeaking()
                val stopOnly = PassiveMonitoringPolicy.stopOnly(isForegroundTaskActive(), speakingDuringCapture)
                if (stopOnly != previousStopOnly) {
                    stopAudio.clear()
                    passiveWakeAudio.clear()
                    kwsAudio.clear()
                    window.reset()
                    passiveSpeechActive = false
                    passiveSilenceChunks = 0
                    stopSilence = 0
                    previousStopOnly = stopOnly
                    continue
                }
                if (stopOnly) {
                    if (stopAudio.size == 0) { stopBufferHadPlayback = false; stopCapture = chunkCapture }
                    stopBufferHadPlayback = stopBufferHadPlayback || speakingDuringCapture
                    val speech = hasSpeechActivity(pcmData)
                    if (speech || stopAudio.size > 0) stopAudio.add(pcmData)
                    stopSilence = if (speech) 0 else stopSilence + 1
                    if (stopAudio.size > 0 && (stopSilence >= 2 || stopAudio.isFull)) {
                        val stopComplete = !stopAudio.isFull
                        val pcm = stopAudio.toByteArray()
                        stopAudio.clear()
                        stopSilence = 0
                        val capturedPlayback = stopBufferHadPlayback
                        if (!stopCapture.isCurrent()) continue
                        stopCapture = admitTranscription(stopCapture)
                        iterationTrace = stopCapture.latencyToken
                        val text = (transcribeAudio(pcm, stopCapture) as? Result.Success)?.data
                        if (AgentRuntimeGate.isEnabled() && text != null && EmergencyStopPolicy.accepts(text,
                                capturedPlayback || isAgentSpeaking(), recorder.isEchoCancellationAvailable(),
                                recorder.isEchoCancellationEnabled(), VoiceCapturePolicy.isCallAudioActive(audioManager.mode),
                                foregroundSessionActive || passiveHandoff.paused()) &&
                                (!isForegroundTaskActive() || VoiceControlPolicy.payload(text) != text.trim())) dispatchVoice(text, stopCapture)
                        else if (UtteranceCompletionPolicy.eligible(UtteranceCompletionPolicy.endpointReason(stopComplete), text) && text != null && !capturedPlayback && !isAgentSpeaking() && emergencyCaptureAllowed() &&
                            awaitingVoiceConfirmation && stopCapture.requestId != "UNKNOWN" && stopCapture.captureStartMono > 0 &&
                            stopCapture.liveReviewId != null && stopCapture.liveReviewId == captureMetadataProvider?.invoke()?.liveReviewId &&
                            (VoiceConfirmationPolicy.decision(text, false) != null || VoiceConfirmationPolicy.decision(text, true) != null)) {
                            // Forward only a captured, still-live review decision; final request binding stays in admission.
                            dispatchVoice(text, stopCapture)
                        }
                    }
                    continue // No wake cues, ordinary command dispatch or KWS in this mode.
                }
                if (!window.active) {
                    val hasSpeech = hasSpeechActivity(pcmData)
                    var passiveAccepted = 0
                    if (passiveSpeechActive || hasSpeech) {
                        if (passiveWakeAudio.size == 0) passiveCapture = chunkCapture
                        passiveSpeechActive = true
                        passiveAccepted = passiveWakeAudio.add(pcmData)
                        passiveSilenceChunks = if (hasSpeech) 0 else passiveSilenceChunks + 1
                    }

                    val matched = spotKeyword(kwsAudio, pcmData)
                    if (!serviceJob.isActive) break
                    if (!ordinarySpeechAllowed(captureGeneration)) continue
                    if (matched) {
                        if (!wakeActivationGate.tryActivate(SystemClock.elapsedRealtime())) {
                            Logger.i("VoiceService: duplicate wake detection suppressed")
                            passiveWakeAudio.clear()
                            kwsAudio.clear()
                            passiveSpeechActive = false
                            passiveSilenceChunks = 0
                            continue
                        }
                        Logger.i("VoiceService: wake phrase detected by keyword spotter")
                        // Keep this speech burst. The wake word and command often arrive in one
                        // utterance; stopping here used to discard one-breath commands.
                        stopAudio.clear()
                        stopSilence = 0
                        window.begin(withWake = true, prefixBytes = passiveWakeAudio.size - passiveAccepted)
                        commandCapture = if (passiveWakeAudio.size > 0) passiveCapture else chunkCapture
                        commandAudio.add(passiveWakeAudio.toByteArray())
                        // Preserve the end of a read straddling the passive buffer boundary.
                        if (passiveAccepted < pcmData.size) {
                            commandAudio.add(if (passiveAccepted == 0) pcmData else pcmData.copyOfRange(passiveAccepted, pcmData.size))
                        }
                        passiveWakeAudio.clear()
                        kwsAudio.clear()
                        passiveSpeechActive = false
                        passiveSilenceChunks = 0
                        if (commandAudio.isFull) {
                            // An exceptionally delayed read cannot safely seed a clipped grant.
                            window.reset()
                            updateNotification(UtteranceCompletionPolicy.SHORTER_CUE)
                            continue
                        }
                        window.observe(pcmData.size, hasSpeech)
                        VoiceAgentRuntime.transition(VoiceAgentState.WAKE_DETECTED, "keyword spotter match")
                        updateNotification("Wake detected — capturing command...")
                    } else if (
                        passiveSpeechActive &&
                        (passiveSilenceChunks >= 2 || passiveWakeAudio.isFull)
                    ) {
                        // Unmatched audio is never transcribed, even when it sounds like a command.
                        passiveWakeAudio.clear()
                        passiveSpeechActive = false
                        passiveSilenceChunks = 0
                    }
                } else {
                    // Retain every post-wake chunk. Previously only the final (usually silent)
                    // chunk reached STT, so wake detection succeeded but the actual command was
                    // discarded and recognition appeared random or empty.
                    if (commandAudio.size == 0 && !window.rolling) commandCapture = chunkCapture
                    val accepted = commandAudio.add(pcmData)
                    val decision = window.observe(accepted, hasSpeechActivity(pcmData))
                    if (decision == WakeCommandWindow.Decision.NO_SPEECH) {
                        window.reset()
                        VoiceAgentRuntime.transition(VoiceAgentState.WAKE_LISTENING, "command onset timeout")
                        updateNotification(WakeLaneTruth.LISTENING)
                        continue
                    }
                    // A stalled recorder can deliver up to 60 s. Never silently clip the
                    // spill or enter the next iteration with an already-full segment.
                    val limited = decision == WakeCommandWindow.Decision.LIMIT ||
                        pcmData.size - accepted >= PcmChunkAccumulator.DEFAULT_MAX_BYTES
                    if (limited || decision == WakeCommandWindow.Decision.DECODE || commandAudio.isFull) {
                        val roll = !limited && commandAudio.isFull && decision == WakeCommandWindow.Decision.WAIT
                        val commandPcm = commandAudio.toByteArray()
                        commandAudio.clear()
                        if (roll && accepted < pcmData.size) {
                            commandAudio.add(pcmData.copyOfRange(accepted, pcmData.size))
                        }
                        if (!commandCapture.isCurrent()) { window.reset(); continue }
                        commandCapture = admitTranscription(commandCapture)
                        iterationTrace = commandCapture.latencyToken
                        val transcript = transcribeAudio(commandPcm, commandCapture)
                        if ((transcript as? Result.Success)?.data?.let(VoiceControlPolicy::isStop) == true && emergencyCaptureAllowed()) {
                            window.reset()
                            dispatchVoice((transcript as Result.Success).data, commandCapture)
                            continue
                        }
                        if (!ordinarySpeechAllowed(captureGeneration)) { window.reset(); continue }
                        if (limited) {
                            window.reset()
                            VoiceAgentRuntime.transition(VoiceAgentState.WAKE_LISTENING, "command duration limit")
                            updateNotification(UtteranceCompletionPolicy.SHORTER_CUE)
                            continue
                        }
                        val decoded = (transcript as? Result.Success)?.data.orEmpty()
                        if (decoded.isNotBlank() && !UtteranceCompletionPolicy.reliable(decoded,
                                sharedVoiceModuleProvider?.invoke()?.lastSttConfidence ?: 0f)) {
                            window.reset()
                            updateNotification(WakeLaneTruth.LISTENING)
                            continue
                        }
                        // A successful blank decode of trailing silence is not a lost spoken segment.
                        // Never dispatch a partial command on decoder failure or missing speech.
                        if (decoded.isBlank() && !(transcript is Result.Success && !roll && window.silentTail())) {
                            window.reset()
                            VoiceAgentRuntime.transition(VoiceAgentState.WAKE_LISTENING, "command not recognized")
                            updateNotification(if (roll) UtteranceCompletionPolicy.SHORTER_CUE else WakeLaneTruth.LISTENING)
                            continue
                        }
                        if (roll) {
                            window.retain(decoded)
                            window.startNextSegment()
                            if (accepted < pcmData.size) {
                                val rest = pcmData.copyOfRange(accepted, pcmData.size)
                                if (window.observe(rest.size, hasSpeechActivity(rest)) == WakeCommandWindow.Decision.LIMIT) {
                                    window.reset()
                                    VoiceAgentRuntime.transition(VoiceAgentState.WAKE_LISTENING, "command spill limit")
                                    updateNotification(UtteranceCompletionPolicy.SHORTER_CUE)
                                    continue
                                }
                            }
                            updateNotification("Captured — keep going…")
                            continue
                        }
                        finishWakeCommand(window, decoded, captureGeneration, commandCapture)
                    }
                }
            } catch (e: Exception) {
                iterationOutcome = if (e is kotlinx.coroutines.CancellationException) LatencyOutcome.CANCELLED else LatencyOutcome.FAILED
                if (e is kotlinx.coroutines.CancellationException) throw e
                Logger.e("VoiceService: Error in spotting loop", e)
                window.reset()
                // 0C-11: Defensive stop on error
                if (recorder.isRecording()) {
                    recorder.stop()
                }
                delay(500)
            } finally {
                VoiceLatency.recorder.closeCapture(iterationTrace,
                    if (!serviceJob.isActive || captureGeneration != GlobalTaskCancellation.generation)
                        LatencyOutcome.CANCELLED else iterationOutcome)
            }
        }
    }

    private fun ordinarySpeechAllowed(generation: Long): Boolean = generation == GlobalTaskCancellation.generation && serviceJob.isActive && AgentRuntimeGate.isEnabled() && SpeechNativeSafety.isSafe() &&
        PassiveMonitoringPolicy.ordinaryAllowed(isForegroundTaskActive(), isAgentSpeaking(), foregroundSessionActive || passiveHandoff.paused()) &&
        !VoiceCapturePolicy.isCallAudioActive(audioManager.mode)

    private fun emergencyCaptureAllowed(): Boolean = serviceJob.isActive && AgentRuntimeGate.isEnabled() && SpeechNativeSafety.isSafe() &&
        PassiveMonitoringPolicy.canCapture(isAgentSpeaking(), recorder.isEchoCancellationAvailable(),
            recorder.isEchoCancellationEnabled(), VoiceCapturePolicy.isCallAudioActive(audioManager.mode),
            foregroundSessionActive || passiveHandoff.paused())

    private fun hasSpeechActivity(pcmData: ByteArray): Boolean {
        return speechDetector.hasSpeech(pcmData)
    }

    private suspend fun transcribeAudio(pcmData: ByteArray, capture: VoiceAdmissionTicket): Result<String> {
        if (!capture.isCurrent()) return Result.Error("Stale capture")
        val trace = capture.latencyToken
        VoiceLatency.recorder.mark(trace, LatencyStage.ENDPOINT_DECISION)
        val result = sharedVoiceModuleProvider?.invoke()?.transcribePcm(pcmData, trace)
            ?: Result.Error("Shared offline STT is unavailable")
        if (!capture.isCurrent()) {
            VoiceLatency.recorder.closeCapture(trace, LatencyOutcome.CANCELLED)
            return Result.Error("Stale capture")
        }
        if (result is Result.Error) VoiceLatency.recorder.closeCapture(trace, LatencyOutcome.FAILED)
        // Successful dispatch transfers the trace to the task. Decode completion is NOT task success.
        return result
    }

    private fun injectedTicket(intent: Intent, text: String, generation: Long): VoiceAdmissionTicket {
        // Missing legacy extras stay UNKNOWN. No provider call at delayed Intent delivery.
        val requestId = intent.getStringExtra("voice_request_id") ?: "UNKNOWN"
        val evidencePackage = intent.getStringExtra("voice_app_package")
        val evidence = evidencePackage?.let { com.unoone.agent.core.voice.UnderlyingAppEvidence(
            it, intent.getIntExtra("voice_app_window", -1), intent.getLongExtra("voice_app_observed", 0L),
            intent.getBooleanExtra("voice_app_is_application", false), intent.getBooleanExtra("voice_app_is_overlay", true)) }
        return VoiceAdmissionTicket(text, generation, requestId,
            intent.getLongExtra("voice_capture_start", 0L), evidence,
            intent.getStringExtra("voice_review_id"), VoiceLatency.recorder.forRequest(requestId))
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, createNotification(text))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "UnoOne Voice Assistant",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Background listener for hands-free commands"
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    private fun createNotification(text: String = WakeLaneTruth.STARTING): Notification {
        // User-perceptible microphone FGS notification (Play policy): makes background mic capture
        // explicit and gives the user a visible, ongoing signal. No silent background voice mode.
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .addAction(android.R.drawable.ic_media_pause, "Stop", android.app.PendingIntent.getBroadcast(
                this, 701, Intent("com.unoone.agent.STOP_ALL_TASKS").setClassName(packageName, "com.unoone.agent.TaskStopReceiver"),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE))
            // The title follows the truth: it says "listening" only while the mic lane can hear.
            .setContentTitle(WakeLaneTruth.title(text))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .apply {
                // When voice cannot listen, one tap opens the app on the screen that fixes it.
                if (WakeLaneTruth.needsSetupTap(text)) packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    launch.putExtra("unoone_open_route", WakeLaneTruth.SETUP_ROUTE)
                    setContentIntent(android.app.PendingIntent.getActivity(this@VoiceService, 702, launch,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE))
                }
            }
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        val registered = liveService.get()
        if (registered?.get() === this) liveService.compareAndSet(registered, null)
        kwsLifecycle.invalidate()
        engineInitJob?.cancel()
        monitoringJob?.cancel()
        // Cancel the SupervisorJob so any stray child coroutine on serviceScope can't outlive the service.
        serviceJob.cancel()
        // Revoke capture immediately, independently of a possibly stuck native decoder.
        recorder.closeCapture()
        // Release decoder ownership only after actual child acknowledgement; never free live JNI.
        CoroutineScope(Dispatchers.IO).launch {
            drainVoiceService(
                stopCapture = { recorder.stop(); Unit },
                awaitDecoder = { serviceJob.join() },
                releaseDecoder = { /* checked disposal follows under shared language ownership */ }
            )
            VoiceModule.closeSpeechLifecycle { kwsLifecycle.close() }
        }
        wakeActivationGate.reset()
        VoiceAgentRuntime.transition(
            if (AgentRuntimeGate.isEnabled()) VoiceAgentState.PAUSED else VoiceAgentState.DISABLED,
            "voice service stopped"
        )
        Logger.i("VoiceService: Stopped")
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // START_STICKY handles ordinary system recreation. Calling startForegroundService() from
        // this background callback is rejected for microphone services on Android 14+ and left a
        // dead ServiceRecord on HyperOS. MainActivity resume and a bubble tap are the legal,
        // user-visible recovery points.
        Logger.i("VoiceService: task removed; awaiting sticky or visible-UI recovery")
        super.onTaskRemoved(rootIntent)
    }
}
