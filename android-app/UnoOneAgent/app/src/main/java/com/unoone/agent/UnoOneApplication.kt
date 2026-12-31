package com.unoone.agent

import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.background.AgentTaskRuntime
import com.unoone.agent.background.AgentTaskScheduler
import com.unoone.agent.assistant.AssistantSweepScheduler
import com.unoone.agent.organizer.ReminderScheduler
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Process
import androidx.core.content.edit
import com.unoone.agent.model.ModelDownloadWorker
import androidx.work.WorkManager
import com.unoone.agent.core.model.BrainModelSpec
import com.unoone.agent.core.model.BrainSelectionPolicy
import com.unoone.agent.storage.PreferencesManager
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import com.unoone.agent.core.model.BrainModelRegistry
import com.unoone.agent.core.model.ExclusiveBrainLeaseState
import com.unoone.agent.core.model.E4bRuntimeCoordinator
import com.unoone.agent.core.model.E4bRuntimeState
import com.unoone.agent.core.model.Result
import com.unoone.agent.core.runtime.AgentRuntimeController
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.util.Logger
import com.unoone.agent.di.DatabaseProvider
import com.unoone.agent.modelmanager.ModelManager
import com.unoone.agent.safety.AuditLogger
import com.unoone.agent.voice.VoiceAgentRuntime
import com.unoone.agent.voice.VoiceAgentState
import com.unoone.agent.voice.VoiceLanguage
import com.unoone.agent.voice.VoiceModule
import com.unoone.agent.voice.VoiceService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class UnoOneApplication : Application(), AgentRuntimeController {

    lateinit var orchestrator: AgentOrchestrator
    lateinit var livingMemoryService: com.unoone.agent.life.LivingMemoryService
        private set

    /**
     * Single app-scoped mirror routing note/memory writes to the shared drive
     * vault (write-through while the vault is open, queued otherwise).
     * Used by the orchestrator/executor and by MainActivity's ViewModels.
     */
    lateinit var vaultMirror: com.unoone.agent.vaultbridge.VaultMirror
    lateinit var vaultHydrator: com.unoone.agent.vaultbridge.VaultHydrator
    /** Notes and reminders in one sentence; null until the app has started. */
    @Volatile var keeper: com.unoone.agent.life.KeeperService? = null
        private set

    var databaseRecoveryMessage: String? = null
        private set

    val taskRuntime: com.unoone.agent.task.NativeTaskRuntime get() = orchestrator.taskRuntime

    lateinit var sharedVoiceModule: VoiceModule
        private set

    /** Speak a reminder when its notification fires. Offline TTS only; never interrupts a capture. */
    fun announceReminder(title: String, generation: Long) {
        val delivery = com.unoone.agent.organizer.ReminderRuntime.captureDeliveryGeneration()
        appScope.launch(Dispatchers.IO) {
            val runtime = com.unoone.agent.organizer.ReminderRuntime
            if (runtime.captureDeliveryGeneration() != delivery || !runtime.canRun(this@UnoOneApplication, generation) ||
                !sharedVoiceModule.isForegroundCaptureIdle()) return@launch
            try {
                if (sharedVoiceModule.speakAwait("Reminder: $title") is Result.Error)
                    Logger.w("Reminder audio unavailable. Notification already submitted.")
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { Logger.w("Reminder audio failed. Notification already submitted.") }
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _isAgentEnabled = MutableStateFlow(true)
    override val isAgentEnabled: StateFlow<Boolean> = _isAgentEnabled.asStateFlow()

    private val selectionState = com.unoone.agent.core.task.ModelSelectionState<BrainModelSpec>()
    private val preferences by lazy { PreferencesManager(this) }
    val brainProviderPreferences by lazy { BrainProviderPreferences(this) }
    private val selectedProfile: BrainModelSpec? get() = selectionState.current()?.spec

    /** One-time migration only. Never await native/model ownership while holding selection. */
    suspend fun resolveBrainSelection(): com.unoone.agent.core.task.ModelSelectionState.Snapshot<BrainModelSpec> =
        withContext(Dispatchers.IO) {
            selectionState.current()?.let { return@withContext it }
            // Filesystem verification is outside the short selection lock. resolve() rechecks
            // publication, so a concurrent explicit selection can never be overwritten by migration.
            // The legacy E4B install check is gone with the E4B profile; any persisted E4B id
            // resolves to the E2B default inside resolve() itself.
            val migrated = BrainSelectionPolicy.resolve(preferences.selectedBrainManifestId, false)
            selectionState.resolve {
                preferences.setSelectedBrainManifestId(migrated.manifestId)
                migrated
            }
        }

    suspend fun resolveSelectedBrain(): BrainModelSpec = resolveBrainSelection().spec
    fun captureBrainSelection(spec: BrainModelSpec) = selectionState.capture(spec)
    fun isBrainSelectionCurrent(request: com.unoone.agent.core.task.ModelSelectionState.Snapshot<BrainModelSpec>): Boolean =
        selectionState.current() === request
    suspend fun checkBrainSelection(request: com.unoone.agent.core.task.ModelSelectionState.Snapshot<BrainModelSpec>) =
        selectionState.checkCurrent(request)
    fun isSelectedBrain(manifestId: String): Boolean = selectedProfile?.manifestId == manifestId

    /** Explicit selection: cancel/join OUTSIDE locks, then model -> short selection publication.
     * Close ACK and preference publication are one model transaction (no demand-load gap).
     */
    suspend fun selectBrainProfile(profile: BrainModelSpec, experimentalConsent: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        val generation = GlobalTaskCancellation.generation
        try {
            selectionState.replace(profile,
                cancelPending = { modelLoadJob?.cancelAndJoin() },
                checkActive = {
                    check(AgentRuntimeGate.isEnabled() && generation == GlobalTaskCancellation.generation) {
                        "Brain selection revoked"
                    }
                },
                beforePublish = {
                    check(brainProviderPreferences.hasConsent(profile) || experimentalConsent) {
                        "Explicit experimental consent is required for ${profile.displayName}."
                    }
                    check(!ExclusiveBrainLeaseState.isActive()) {
                        "Close the active exclusive mode before changing the brain." }
                    orchestrator.cancelLlmInference("explicit brain selection")
                    check(orchestrator.unloadLlmModel() && !orchestrator.isPhoneBrainResident()) {
                        "Previous model did not acknowledge unload; selection is unchanged."
                    }
                },
                persist = {
                    // No fallible side effect after selection persistence: a consent failure
                    // must not leave committed B preferences with an unpublished B snapshot.
                    if (experimentalConsent) brainProviderPreferences.grantConsent(it)
                    preferences.setSelectedBrainManifestId(it.manifestId)
                })
            Result.Success(Unit)
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (error: Exception) {
            Result.Error("Could not select ${profile.displayName}: ${error.message}", error)
        }
    }

    /** Prevents startup/onResume/memory-recovery callers from queueing duplicate multi-GB loads. */
    private val modelLoadGate = ModelLoadGate()
    @Volatile private var modelLoadJob: Job? = null

    /**
     * 2026-11-15 owner cure: the cold-boot chip story. The multi-GB brain load brackets its
     * whole lifecycle on this gate (tryAcquire → invokeOnCompletion release), so an acquired
     * gate is exactly "a brain load is in flight". The offline-mode ladder reports MODEL_LOADING
     * from this instead of flashing a false "NO MODEL · tap to install" for the boot seconds.
     */
    fun isBrainLoadInFlight(): Boolean = modelLoadGate.isInFlight()

    /** The one mail account and the read-only inbox reader (2026-11-30). */
    val mailDesk: com.unoone.agent.mail.MailDesk by lazy { com.unoone.agent.mail.MailDesk(this) }

    override fun onCreate() {
        super.onCreate()
        appContext = applicationContext
        val persistedEnabled = getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AGENT_ENABLED, true)
        AgentRuntimeGate.setEnabled(persistedEnabled)
        com.unoone.agent.organizer.ReminderRuntime.install(applicationContext)
        _isAgentEnabled.value = persistedEnabled
        // 2026-12-22 BrainWarmHook: the sticky VoiceService restart carries no brain; register the
        // app-owned warm restore so background restarts reload from the remembered selection.
        com.unoone.agent.core.voice.BrainWarmHook.requestWarmLoad = { reloadLlmIfUnloaded() }
        Logger.i("UnoOne V2 starting — agent ${if (persistedEnabled) "enabled" else "disabled"}")

        val db = try { DatabaseProvider.getDatabase(this) } catch (error: Exception) {
            databaseRecoveryMessage = error.message ?: "Local database recovery required. Do not clear data or uninstall."
            AgentRuntimeGate.setEnabled(false)
            _isAgentEnabled.value = false
            Logger.e("Database recovery required; agent startup refused", error)
            return
        }
        // Independent local storage: startup must not expire records based on an old USB-cache
        // TTL. Synced rows, unsynced changes, tombstones and audit history survive offline use.
        val settingsPrefs = getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
        if (!settingsPrefs.getBoolean(KEY_PRIVATE_LOG_MIGRATION, false)) {
            appScope.launch(Dispatchers.IO) {
                runCatching { db.actionLogDao().redactLegacyPrivateContent() }
                    .onSuccess {
                        settingsPrefs.edit { putBoolean(KEY_PRIVATE_LOG_MIGRATION, true) }
                        Logger.i("UnoOneApplication: legacy private log fields removed")
                    }
                    .onFailure { Logger.e("UnoOneApplication: private log migration failed", it) }
            }
        }

        sharedVoiceModule = VoiceModule(this)
        // 2026-12-20 say-same acoustic biasing: installed-app labels boost recognition — universal
        // over the live launcher index; any phone gets its own app vocabulary boosted, any accent.
        // 2026-12-20: hotword acoustic biasing removed — bare-word hotword files SIGSEGV inside
        // Sherpa's native tokenizer (tombstone_31). Say-same stays at the resolver layer.
        VoiceService.sharedVoiceModuleProvider = { sharedVoiceModule }
        // Mobile SmartDeploy gate (owner directive 2026-11-26): the required
        // voice/language pack installs autonomously at app start — Wi-Fi only,
        // idempotent, progress surfaced on the home screen. Until it is verified
        // the phone physically cannot hear a word.
        com.unoone.agent.smartdeploy.SmartDeployMobile.autoInstallRequiredPacks(appContext)
        // Sherpa model construction performs file I/O and native initialization. Keep it off the
        // main thread so a cold offline launch cannot freeze Compose while voice models warm up.
        if (persistedEnabled) {
            appScope.launch(Dispatchers.IO) {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val modelBaseDir = (getExternalFilesDir(null)?.absolutePath ?: filesDir.absolutePath) + "/models"
                val speech = sharedVoiceModule.reinitForLanguage(modelBaseDir)
                if (speech.first is com.unoone.agent.core.model.Result.Error || speech.second is com.unoone.agent.core.model.Result.Error)
                    Logger.w("Startup speech unavailable; staged packs require explicit activation")
            }
        }

        // The vault mirror exists before the orchestrator so voice-created
        // notes and user memories canonicalise to the drive from the start.
        vaultMirror = com.unoone.agent.vaultbridge.VaultMirror(
            noteDao = db.noteDao(),
            memoryDao = db.memoryDao(),
            tombstoneDao = db.pendingTombstoneDao(),
            writerProvider = { com.unoone.agent.vaultbridge.VaultConnection.writer() },
            deviceId = com.unoone.agent.vaultbridge.VaultDeviceId.getOrCreate(this),
            pendingWriteDao = db.pendingWriteDao(),
            skillDao = db.skillDao(),
            turnDao = db.conversationTurnDao(),
        )

        // The pull half of the shared vault: hydrates records authored on
        // other hosts (Power, another phone) into the cache on unlock.
        vaultHydrator = com.unoone.agent.vaultbridge.VaultHydrator(
            memoryDao = db.memoryDao(),
            skillDao = db.skillDao(),
            turnDao = db.conversationTurnDao(),
            readerProvider = { com.unoone.agent.vaultbridge.VaultConnection.reader() },
            pendingWriteDao = db.pendingWriteDao(),
        )

        orchestrator = AgentOrchestrator(
            this,
            db.noteDao(),
            db.actionLogDao(),
            db.memoryDao(),
            db.skillDao(),
            vaultMirror = vaultMirror,
            conversationDao = db.conversationTurnDao(),
            notificationDao = db.notificationEventDao(),
            envLearningRecorder = com.unoone.agent.envlearning.EnvLearningRecorder(
                memoryDao = db.memoryDao(),
                deviceIdProvider = {
                    com.unoone.agent.vaultbridge.VaultDeviceId.getOrCreate(this)
                },
                onEnvFactRecorded = { rowId -> vaultMirror.onEnvFactRecorded(rowId) },
            )
        )
        orchestrator.setVoiceModule(sharedVoiceModule)
        // "Your day": read-only brief from this phone's own signals (no model, no write).
        // The Keeper: notes and reminders in one sentence, on the existing note store and reminder engine.
        val keeperService = com.unoone.agent.life.KeeperService(this, db,
            onNoteSaved = { id -> vaultMirror.onNoteCreated(id) },
            onMemoryChanged = { id -> vaultMirror.onMemoryUpserted(id) },
            onMemoryDeleted = { row -> vaultMirror.onRowDeleted(row.vaultRecordId, com.unoone.agent.vault.VaultSyncPlanner.Kind.MEMORY) })
        keeper = keeperService
        orchestrator.keeperProvider = { text, voiceLocked -> keeperService.handle(text, voiceLocked) }
        com.unoone.agent.life.KeeperSignals.start(this, appScope, keeperService)
        val myDay = com.unoone.agent.life.MyDayService(this, db, keeperService)
        orchestrator.myDayProvider = { kind -> myDay.brief(kind) }
        val quickPhone = com.unoone.agent.phonecontrol.PhoneControl(this)
        val quickAnswers = com.unoone.agent.life.QuickAnswers(this, { com.unoone.agent.privacy.OfflineOnly.isOn(this) },
            { name -> (quickPhone.resolveContactName(name) as? com.unoone.agent.core.model.Result.Success)?.data })
        val standingOrders = com.unoone.agent.life.StandingOrders(this) { order ->
            orchestrator.ownsSpoken(order) || orchestrator.ownsQuick(com.unoone.agent.core.voice.SpokenCommand.clean(order))
        }
        // The planner and standing orders read the owner's own words (a meeting's title, the order
        // itself); the other quick answers read the tidied sentence.
        orchestrator.quickAnswerProvider = { said ->
            quickAnswers.plan(said) ?: standingOrders.handle(said)
                ?: com.unoone.agent.research.PublicResearch.route(this, said)
                ?: com.unoone.agent.research.PublicBiography.route(this, said)
                ?: mailDesk.handle(com.unoone.agent.core.voice.SpokenCommand.clean(said))
                ?: quickAnswers.handle(com.unoone.agent.core.voice.SpokenCommand.clean(said))
        }
        AgentTaskRuntime.onResult = { task, receipt -> com.unoone.agent.life.StandingOrders.show(this, task, receipt) }
        orchestrator.promiseDismissProvider = { text -> myDay.dismissPromise(text) }
        // Reply lane: "reply to Amma saying …" → the ordinary WhatsApp-draft command for the one matching sender.
        orchestrator.replyExpander = { said ->
            if (com.unoone.agent.life.ReplyLane.candidates(said).isEmpty()) null else {
                val rows = db.notificationEventDao().recent(200).map { com.unoone.agent.life.LifeFacts.Signal(it.packageName, it.title, it.text, it.postedAt) }
                com.unoone.agent.life.ReplyLane.resolveAll(said, rows, System.currentTimeMillis())?.let { (to, reply) -> com.unoone.agent.life.ReplyLane.command(to, reply.text) }
            }
        }
        // Living memory: what the owner asks UnoOne to remember — on this phone only.
        // Remembered sentences and taught phrases are backed up to the encrypted vault like other user memories.
        val memoryChanged: suspend (Long) -> Unit = { id -> vaultMirror.onMemoryUpserted(id) }
        val memoryDeleted: suspend (com.unoone.agent.storage.entity.MemoryEntity) -> Unit =
            { row -> vaultMirror.onRowDeleted(row.vaultRecordId, com.unoone.agent.vault.VaultSyncPlanner.Kind.MEMORY) }
        // 2026-12-22 owner-facing Memory screen reuses THIS service — the same vault-mirrored
        // write path as the voice forget/remember lane, so vault receipts stay identical.
        livingMemoryService = com.unoone.agent.life.LivingMemoryService(db.memoryDao(), memoryChanged, memoryDeleted)
        val livingMemory = livingMemoryService
        // What the brain may answer from: what the owner asked UnoOne to remember, and what they wrote in their notes.
        orchestrator.ownerFactsProvider = { question ->
            (com.unoone.agent.life.LivingMemory.relevant(question, livingMemory.facts()) + keeperService.notesFor(question)).distinct().take(6)
        }
        orchestrator.taughtPhrases = com.unoone.agent.life.TaughtPhraseService(db.memoryDao(), memoryChanged, memoryDeleted) { phrase -> orchestrator.meansSomething(phrase) }
        // Learning from use: brain-planned requests that succeeded become worked examples for the planner.
        val usageLearner = com.unoone.agent.life.UsageLearnerService(db.memoryDao())
        orchestrator.usageRecorder = { command, tool, args -> usageLearner.record(command, tool, args) }
        orchestrator.setUsageExamplesProvider { command -> usageLearner.linesFor(command) }
        // "forget how I use you" wipes everything learned from use; every other sentence goes on to living memory as before.
        orchestrator.livingMemoryProvider = { text, implicit ->
            if (com.unoone.agent.life.UsageLearner.isClearAsk(text)) com.unoone.agent.life.UsageLearner.clearedReply(usageLearner.clear())
            else livingMemory.handle(text, implicit)
        }
        // Learning from messages: rules pick candidates, the brain answers YES/NO, the owner accepts.
        val messageLearner = com.unoone.agent.life.MessageLearnerService(this, db, livingMemory,
            judge = { question -> orchestrator.judgeYesNo(question) }, brainLoaded = { orchestrator.isLlmLoaded() })
        orchestrator.messageLearnerProvider = { text -> messageLearner.handle(text) }
        // The vault has no password: it opens with the phone's own lock and closes only when the phone locks.
        com.unoone.agent.vaultbridge.PhoneLockWatcher.start(this)
        com.unoone.agent.vaultbridge.LocalVaultSetup.refresh(this)
        // Preserve the next morning or evening self-update across app restarts.
        com.unoone.agent.life.SelfDigestWorker.schedule(this)
        orchestrator.conversationMoved = { text ->
            standingOrders.conversationMoved(text)
            keeperService.conversationMoved(text)
            keeperService.forgetLastMade(text)
            if (com.unoone.agent.life.MessageLearner.parse(text) == null) messageLearner.closeList()
            if (com.unoone.agent.life.LivingMemory.parse(text) !is com.unoone.agent.life.LivingMemory.Ask.ReplaceOffered) livingMemory.closeOffer()
        }
        // Offline only is also enforced inside the web fetchers themselves, so no caller can go around it.
        com.unoone.agent.localbrain.RAGManager.networkAllowed = { !com.unoone.agent.privacy.OfflineOnly.isOn(this) }
        // 2026-12-22 harness audit B7: the CHAT lane's web fetch carries the SAME privacy wording
        // as the tool lanes — the switch's blocked wording and the "what went out" notice ride
        // the app-owned OfflineOnly text, never planner literals.
        com.unoone.agent.localbrain.GemmaPlanner.readerAllowed = {
            com.unoone.agent.privacy.OfflineOnly.readerEnabled(this)
        }
        com.unoone.agent.localbrain.GemmaPlanner.offlineNoticeProvider = {
            if (com.unoone.agent.privacy.OfflineOnly.isOn(this))
                com.unoone.agent.privacy.OfflineOnly.blocked("web research")
            else null
        }
        com.unoone.agent.localbrain.GemmaPlanner.onlineNoticeProvider = { terms ->
            com.unoone.agent.privacy.OfflineOnly.RESEARCH_PROVIDER.let {
                com.unoone.agent.privacy.OfflineOnly.onlineNotice("web research ($terms) via $it")
            }
        }
        // Background agent: scheduled tasks execute through THIS orchestrator — the same
        // admission, safety pipeline and verified lanes as an interactive command — and report
        // honest receipts. The wrapper also REMEMBERS the run (assistant_run_trails + a
        // NEEDS_USER/FAILED ledger entry the briefing leg rides) and wakes the assistant
        // sweep, so the 24/7 lane sees fresh activities immediately.
        AgentTaskRuntime.executor = { text, generation ->
            val startedAt = System.currentTimeMillis()
            val receipt = orchestrator.processCommandWithReceipt(text, generation)
            try {
                val runDb = DatabaseProvider.getDatabase(this)
                runDb.assistantRunTrailDao().insert(
                    com.unoone.agent.storage.entity.AssistantRunTrailEntity(
                        id = java.util.UUID.randomUUID().toString(),
                        kind = "scheduled",
                        instruction = text.take(512),
                        status = receipt.status,
                        receipt = ("${receipt.reason}: ${receipt.summary}").take(800),
                        startedAt = startedAt,
                        endedAt = System.currentTimeMillis(),
                    )
                )
                runDb.assistantRunTrailDao().retainNewest(
                    com.unoone.agent.assistant.AssistantSweepEngine.TRAIL_RETENTION
                )
                if (receipt.status == "NEEDS_USER" || receipt.status == "FAILED") {
                    val summary = ("${receipt.reason}: ${receipt.summary}").take(180)
                    val key = com.unoone.agent.assistant.AssistantLedger.ledgerKey(text)
                    val value = com.unoone.agent.assistant.AssistantLedger.ledgerValue(receipt.status, summary)
                    val existingLedger = runDb.memoryDao().getByKey(key)
                    if (existingLedger != null) {
                        runDb.memoryDao().update(existingLedger.copy(value = value, updatedAt = System.currentTimeMillis()))
                    } else {
                        runDb.memoryDao().insert(
                            com.unoone.agent.storage.entity.MemoryEntity(
                                key = key, value = value,
                                type = com.unoone.agent.storage.entity.MemoryEntity.TYPE_OUTCOME,
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                // Memory must never break a command: trail/ledger failures are non-fatal.
            }
            AssistantSweepScheduler.wake(this)
            receipt
        }
        appScope.launch(Dispatchers.Default) {
            AgentTaskScheduler.rearm(this@UnoOneApplication)
            AssistantSweepScheduler.arm(this@UnoOneApplication)
            // 2026-11-14 autonomy cure: a package update clears AlarmManager alarms; reconcile on
            // every startup re-arms the exact reminder alarm (self-checked against enabled gate +
            // delivery opt-in) so punctuality survives app updates and process death.
            ReminderScheduler.reconcile(this@UnoOneApplication, db.localReminderDao())
        }
        taskRuntime // initialize app-owned coordinator and recovery metadata before ingress
        if (persistedEnabled) {
            appScope.launch(Dispatchers.IO) {
                orchestrator.skillsModule.ensureBuiltIns()
            }
        }

        AuditLogger.initialize(db.actionLogDao())

        val modelManager = ModelManager(this, db.modelMetadataDao())
        modelManager.ensureModelDirectories()
        // Exact-path and integrity-related filesystem work must never block Application.onCreate.
        appScope.launch(Dispatchers.IO) {
            // Worker-only process startup is model-free. UI resume or an admitted model
            // task requests the selected brain; voice startup remains independently opt-in.
            resolveSelectedBrain()
        }

        // Capture review identity and foreground evidence before any queued decoding.
        VoiceService.captureMetadataProvider = {
            val started = android.os.SystemClock.elapsedRealtime()
            val generation = GlobalTaskCancellation.generation
            val reviewId = orchestrator.unifiedVoice.review.value?.reviewId ?: orchestrator.pendingVoiceReviewId()
            val root = com.unoone.agent.accessibilitycontrol.UnoOneAccessibilityService.getInstance()?.rootInActiveWindow
            val evidence = try {
                root?.packageName?.toString()?.takeIf { it != packageName }?.let {
                    com.unoone.agent.core.voice.UnderlyingAppEvidence(it, root.windowId, started)
                }
            } finally { @Suppress("DEPRECATION") root?.recycle() }
            com.unoone.agent.core.voice.VoiceIngress(java.util.UUID.randomUUID().toString(), "", generation,
                started, evidence, reviewId)
        }
        VoiceService.voiceCommandCallback = { command -> postVoiceCommand(command, Long.MIN_VALUE) }
        VoiceService.voiceTicketCallback = { ticket ->
            appScope.launch { orchestrator.unifiedVoice.accept(ticket.toIngress(), ticket.latencyToken) }
        }
        // When the KWS loop fires a wake word, speak the listening cue through the shared voice
        // module off the audio thread so capture and TTS retain single-owner microphone discipline.
        VoiceService.onWakeWord = {
            if (AgentRuntimeGate.isEnabled()) {
                runCatching {
                    sharedVoiceModule.speakAwait(VoiceLanguage.wakeCue(selectedVoiceLanguage()))
                }.onFailure { Logger.w("UnoOneApplication: wake cue speak failed: ${it.message}") }
            }
        }
        if (persistedEnabled) {
            appScope.launch(Dispatchers.IO) {
                modelManager.repairKwsFromVerifiedEnglishAsr()
                try {
                    VoiceService.start(this@UnoOneApplication)
                } catch (e: Exception) {
                    Logger.e("Failed to auto-start VoiceService", e)
                }
            }
        }
    }

    fun postVoiceCommand(command: String) = postVoiceCommand(command, Long.MIN_VALUE)

    fun postVoiceCommand(command: String, generation: Long) {
        // Legacy service tickets lack capture time/review nonce/source identity. They cannot approve
        // a current review or establish current-screen scope. Do not manufacture those facts at STT end.
        val ingress = com.unoone.agent.core.voice.VoiceIngress(java.util.UUID.randomUUID().toString(), command,
            generation, 0L, null, null)
        postVoiceIngress(ingress)
    }
    fun postVoiceIngress(ingress: com.unoone.agent.core.voice.VoiceIngress) {
        // Independent intake permits a bound approval while the single execution worker is waiting.
        appScope.launch { orchestrator.unifiedVoice.accept(ingress) }
    }

    /**
     * Persistent emergency stop. The gate closes synchronously before teardown begins, so racing
     * callbacks cannot start a new action while resources are being released.
     */
    override fun disableAgent() {
        if (!AgentRuntimeGate.isEnabled()) return
        AgentRuntimeGate.setEnabled(false)
        GlobalTaskCancellation.cancelAll()
        com.unoone.agent.organizer.ReminderRuntime.halt()
        E4bRuntimeCoordinator.transition(E4bRuntimeState.DISABLED, detail = "explicit master disable")
        WorkManager.getInstance(this).cancelUniqueWork(ModelDownloadWorker.UNIQUE_WORK)
        getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE).edit(commit = true) {
            putBoolean(KEY_AGENT_ENABLED, false)
        }
        _isAgentEnabled.value = false

        modelLoadJob?.cancel()
        modelLoadJob = null
        VoiceService.clearAudioOwnership()
        VoiceService.voiceCommandCallback = { }
        VoiceService.onWakeWord = { }
        VoiceService.sharedVoiceModuleProvider = null
        VoiceService.stop(this)
        sharedVoiceModule.stopRecording()
        sharedVoiceModule.stopSpeaking()
        orchestrator.shutdownForDisable()
        val projectionServiceIntent =
            Intent(this, com.unoone.agent.screenshot.MediaProjectionService::class.java)
        stopService(projectionServiceIntent)

        appScope.launch(Dispatchers.IO) {
            runCatching { orchestrator.unloadLlmModel() }
            listOf("voice", "speech", "browser", "document", "uploads").forEach { name ->
                runCatching { java.io.File(cacheDir, name).deleteRecursively() }
            }
        }
        Logger.i("AgentRuntime: disabled; microphone, inference, speech and automation stopped")
        VoiceAgentRuntime.clearForDisable()
    }

    /** Explicit user-only re-enable. No old prompt, recording, or stale task is resumed. */
    override fun enableAgent() {
        if (AgentRuntimeGate.isEnabled()) return
        getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE).edit(commit = true) {
            putBoolean(KEY_AGENT_ENABLED, true)
        }
        AgentRuntimeGate.setEnabled(true)
        // Reminders are always on: switching UnoOne back on arms them again at once.
        appScope.launch(Dispatchers.IO) {
            runCatching { com.unoone.agent.organizer.ReminderScheduler.reconcile(this@UnoOneApplication, DatabaseProvider.getDatabase(this@UnoOneApplication).localReminderDao()) }
        }
        E4bRuntimeCoordinator.transition(E4bRuntimeState.UNLOADED, detail = "explicit re-enable")
        _isAgentEnabled.value = true
        VoiceService.voiceCommandCallback = { command -> postVoiceCommand(command) }
        VoiceService.voiceTicketCallback = { ticket ->
            appScope.launch { orchestrator.unifiedVoice.accept(ticket.toIngress(), ticket.latencyToken) }
        }
        VoiceService.sharedVoiceModuleProvider = { sharedVoiceModule }
        VoiceAgentRuntime.transition(VoiceAgentState.INITIALISING, "explicit enable")
        VoiceService.onWakeWord = {
            if (AgentRuntimeGate.isEnabled()) {
                runCatching {
                    sharedVoiceModule.speakAwait(VoiceLanguage.wakeCue(selectedVoiceLanguage()))
                }
            }
        }
        appScope.launch(Dispatchers.IO) {
            val modelBaseDir = (getExternalFilesDir(null)?.absolutePath ?: filesDir.absolutePath) + "/models"
            val speech = sharedVoiceModule.reinitForLanguage(modelBaseDir)
            if (speech.first is com.unoone.agent.core.model.Result.Error || speech.second is com.unoone.agent.core.model.Result.Error)
                Logger.w("Enabled speech unavailable; staged packs require explicit activation")
            orchestrator.skillsModule.ensureBuiltIns()
            val manager = ModelManager(this@UnoOneApplication)
            manager.ensureModelDirectories()
            manager.repairKwsFromVerifiedEnglishAsr()
            runCatching { VoiceService.start(this@UnoOneApplication) }
                .onFailure { Logger.e("AgentRuntime: failed to restart voice service", it) }

            // The model may have been installed while UnoOne was disabled; resolve it again instead
            // of relying only on the path remembered at process startup.
            val selection = resolveBrainSelection()
            val spec = selection.spec
            val path = manager.resolveBrainLoadPath(spec)
            if (path != null) {
                scheduleLlmLoad(path, selection, "enable")
            }
        }
        Logger.i("AgentRuntime: enabled by explicit user action")
    }

    private fun selectedVoiceLanguage(): String =
        VoiceLanguage.normalize(
            getSharedPreferences(VoiceLanguage.PREF_NAME, Context.MODE_PRIVATE)
                .getString(VoiceLanguage.PREF_KEY, VoiceLanguage.DEFAULT)
        )

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        appScope.launch(kotlinx.coroutines.Dispatchers.Default) { com.unoone.agent.life.OnDeviceRecall.clear() }
        // 2026-12-22 owner liveness cure ("it just closes and has to load the model every time"):
        // the mmap'd engine's idle pages are kernel-reclaimable — the app must NOT volunteer an
        // unload on routine RUNNING_* pressure (HyperOS delivers those constantly). Only a critical
        // signal that holds for 60 seconds unloads the brain, and never while an exclusive mode
        // owns it. UI_HIDDEN never unloads.
        @Suppress("DEPRECATION") when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> return // telemetry only; keep the engine
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                // Debounce (final review P1-2): the 60s window must measure PERSISTENCE — a
                // re-emitted critical signal re-arms nothing; only recovery evidence (a
                // non-critical trim) cancels the pending unload. Otherwise sustained critical
                // pressure would re-delay forever and the engine would never unload.
                if (pendingCriticalUnload?.isActive == true) return
                pendingCriticalUnload = appScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                    kotlinx.coroutines.delay(60_000L)
                    // P1-1: a DB-recovery process is alive BEFORE the orchestrator exists; the
                    // recovery screen must survive any trims forever. Never touch an unloaded field.
                    if (!this@UnoOneApplication::orchestrator.isInitialized) return@launch
                    if (orchestrator.isLlmLoaded() && !ExclusiveBrainLeaseState.isActive()) {
                        Logger.i("UnoOneApplication: critical pressure held 60s; unloading main Gemma brain")
                        runCatching { orchestrator.unloadLlmModel() }
                            .onFailure { Logger.e("UnoOneApplication: LLM unload failed", it) }
                    }
                }
            }
            else -> { // normal/UI-hidden/complete: recovery evidence — critical pressure eased.
                pendingCriticalUnload?.cancel()
                pendingCriticalUnload = null
            }
        }
    }

    private var pendingCriticalUnload: kotlinx.coroutines.Job? = null

    @Volatile private var modelWindow: Any? = null

    internal fun modelWindowResumed(token: Any) {
        modelWindow = token
        reloadLlmIfUnloaded()
    }

    internal fun modelWindowPaused(token: Any) {
        if (modelWindow === token) modelWindow = null
    }

    private fun windowReady(): Boolean {
        if (modelWindow == null) return false
        val power = getSystemService(android.os.PowerManager::class.java) ?: return false
        val keyguard = getSystemService(android.app.KeyguardManager::class.java) ?: return false
        return power.isInteractive && !keyguard.isDeviceLocked && !keyguard.isKeyguardLocked
    }

    /** Runs inside the model lease, after verified path and admission. Never request a
     * permission here. An interrupted foreground load needs a fresh successful receipt. */
    private fun admitAutomaticStart(spec: BrainModelSpec, manager: ModelManager): Boolean {
        if (!AgentRuntimeGate.isEnabled() || ExclusiveBrainLeaseState.isActive() ||
            orchestrator.isLlmLoaded() || !brainProviderPreferences.hasConsent(spec)) return false
        val power = getSystemService(android.os.PowerManager::class.java) ?: return false
        val e2b = spec.id == BrainModelRegistry.GEMMA_4_E2B.id
        val passedAt = if (e2b) manager.latestReceipt(spec.manifestId)?.takeIf { it.passed }?.recordedAtMs else null
        val prefs = getSharedPreferences(SETTINGS_PREFS, MODE_PRIVATE)
        val marker = "e2b_foreground_start_receipt_ms"
        val ready = windowReady()
        val mode = ModelStartPolicy.decide(
            exempt = power.isIgnoringBatteryOptimizations(packageName), resumed = modelWindow != null,
            unlocked = ready, interactive = power.isInteractive, e2b = e2b,
            passedAt = passedAt, consumedAt = prefs.getLong(marker, 0L)
        )
        return when (mode) {
            ModelStartPolicy.Mode.DEFER -> false
            ModelStartPolicy.Mode.EXEMPT -> true
            ModelStartPolicy.Mode.FOREGROUND -> {
                if (!windowReady() || !prefs.edit().putLong(marker, requireNotNull(passedAt)).commit()) return false
                if (!windowReady()) {
                    prefs.edit().remove(marker).commit()
                    return false
                }
                Logger.i("UnoOneApplication: verified foreground E2B restart")
                true
            }
        }
    }

    /** Reloads the main brain only when no exclusive mode currently owns Gemma. */
    fun reloadLlmIfUnloaded() {
        if (!AgentRuntimeGate.isEnabled() || !::orchestrator.isInitialized) return
        if (ExclusiveBrainLeaseState.isActive() || isBrainLoadInFlight()) return
        if (orchestrator.isLlmLoaded()) return
        appScope.launch(Dispatchers.IO) {
            val selection = resolveBrainSelection()
            val path = ModelManager(this@UnoOneApplication).resolveBrainLoadPath(selection.spec) ?: return@launch
            scheduleLlmLoad(path, selection, "recovery")
        }
    }

    /**
     * Starts one native model load at a time. The gate is acquired synchronously before launching
     * the coroutine so an immediate Activity.onResume cannot observe a false-ready state and enqueue
     * another load behind it. LiteRT initialization remains on IO and never occupies the UI thread.
     */
    private fun scheduleLlmLoad(
        path: String,
        selection: com.unoone.agent.core.task.ModelSelectionState.Snapshot<BrainModelSpec>,
        reason: String,
        attempt: Int = 0
    ) {
        val spec = selection.spec
        if (!AgentRuntimeGate.isEnabled()) return
        if (!brainProviderPreferences.hasConsent(spec)) return
        if (!modelLoadGate.tryAcquire()) {
            Logger.i("UnoOneApplication: skipped duplicate $reason ${spec.displayName} load; one is already in flight")
            return
        }
        Logger.i("UnoOneApplication: starting $reason ${spec.displayName} load")
        val job = appScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                if (!AgentRuntimeGate.isEnabled() || !isBrainSelectionCurrent(selection)) return@launch
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                if (ExclusiveBrainLeaseState.isActive()) {
                    Logger.i("UnoOneApplication: cancelled $reason brain load; exclusive mode is active")
                    return@launch
                }
                if (orchestrator.isLlmLoaded()) {
                    Logger.i("UnoOneApplication: skipped $reason brain load; model became ready")
                    return@launch
                }
                // Background loads still require exemption. Foreground E2B restarts must
                // also present a successful local receipt when the native lease is acquired.
                val power = getSystemService(android.os.PowerManager::class.java) ?: return@launch
                if (!power.isIgnoringBatteryOptimizations(packageName) &&
                    (spec.id != BrainModelRegistry.GEMMA_4_E2B.id || !windowReady())) return@launch
                if (!brainProviderPreferences.hasConsent(spec)) return@launch
                owlLoadAdmissionError(spec)?.let { Logger.w(it); return@launch }
                // Boot/enable/recovery auto-load goes through the SAME decide() as explicit load and
                // staged activation (BOOT_LOAD purpose). Evidence beats estimate: a receipt for this
                // device, or a pre-receipt legacy install, keeps previously loaded models loading;
                // physically impossible / lowMemory-now always refuse. "Unknown" is paused, not refused.
                val bootManager = ModelManager(this@UnoOneApplication)
                val decision = runCatching {
                    bootManager.loadDecision(spec.manifestId, com.unoone.agent.core.modeladmission.LoadAdmission.Purpose.BOOT_LOAD)
                }.getOrNull()
                if (decision == null || !decision.allowed) {
                    // 2026-12-22: a MEMORY_PRESSURE_NOW denial is a "not now", not a "never" —
                    // HyperOS reports lowMemory during ordinary use. Retry the recovery lane with
                    // backoff instead of dropping the load until the next visible resume.
                    val backoffMs = when (attempt) { 0 -> 30_000L; 1 -> 120_000L; else -> 0L }
                    if (attempt < 2 && (decision?.reason == "MEMORY_PRESSURE_NOW") &&
                        (reason == "recovery" || reason == "enable")) {
                        Logger.i("UnoOneApplication: $reason load paused by MEMORY_PRESSURE_NOW; retrying in ${backoffMs / 1000}s")
                        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            kotlinx.coroutines.delay(backoffMs)
                            if (AgentRuntimeGate.isEnabled() && !ExclusiveBrainLeaseState.isActive() && !orchestrator.isLlmLoaded()) {
                                scheduleLlmLoad(path, selection, reason, attempt = attempt + 1)
                            }
                        }
                        return@launch
                    }
                    Logger.w("UnoOneApplication: $reason ${spec.displayName} load paused by admission: " +
                        "${decision?.reason ?: "probe unavailable"} ${decision?.note.orEmpty()}")
                    return@launch
                }
                Logger.i("UnoOneApplication: $reason ${spec.displayName} admitted (${decision.reason}; evidence ${decision.evidence})")
                val result = com.unoone.agent.model.NativeBrainPort.loadAndRecord(
                    orchestrator, bootManager, spec, path, lane = "BOOT", recordSmokeFailure = false, selection = selection,
                    beforeStart = { admitAutomaticStart(spec, bootManager) })
                if (result is Result.Success) {
                    // Authority/cleanup is checked while the exact model owner is still held.
                    // Never close here: a newer selection/load may already own the model.
                    Logger.i("UnoOneApplication: ${spec.displayName} load transaction completed ($reason)")
                } else {
                    Logger.w(
                        "UnoOneApplication: ${spec.displayName} $reason load failed: " +
                            (result as? Result.Error)?.message
                    )
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) { Logger.w("UnoOneApplication: $reason load refused/revoked: ${failure.message}") }
        }
        modelLoadJob = job
        // Also runs when cancellation wins before a LAZY job ever enters its body.
        job.invokeOnCompletion {
            if (modelLoadJob === job) modelLoadJob = null
            modelLoadGate.release()
        }
        job.start()
    }

    companion object {
        const val SETTINGS_PREFS = "unoone_settings"
        const val KEY_AGENT_ENABLED = "agent_enabled"
        private const val KEY_PRIVATE_LOG_MIGRATION = "private_log_migration_v2"
        lateinit var appContext: Context
            private set
    }
}
