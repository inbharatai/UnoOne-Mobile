package com.unoone.agent.ui.viewmodel

import android.content.Context
import android.net.ConnectivityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.Observer
import androidx.work.Constraints
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import com.unoone.agent.resolveBrainLoadPath
import com.unoone.agent.owlLoadAdmissionError
import com.unoone.agent.core.model.BrainRuntime
import com.unoone.agent.core.model.BrainExperimentalConsent
import com.unoone.agent.core.model.experimentalConsent
import com.unoone.agent.UnoOneApplication
import com.unoone.agent.core.model.BrainModelSpec
import com.unoone.agent.AgentOrchestrator
import com.unoone.agent.brain.BrainSelfTest
import com.unoone.agent.brain.BrainSelfTestResult
import com.unoone.agent.core.model.BrainModelRegistry
import com.unoone.agent.core.model.Result
import com.unoone.agent.modelmanager.ModelManager
import com.unoone.agent.model.ModelDownloadWorker
import com.unoone.agent.model.NativeBrainPort
import com.unoone.agent.model.StagedActivation
import com.unoone.agent.core.modeladmission.LoadAdmission
import com.unoone.agent.core.modeladmission.NativeLoadReceipt
import java.io.File
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.storage.dao.ModelMetadataDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Drives model installation, health and the selected Gemma brain card. */
class ModelStatusViewModel(
    context: Context,
    modelMetadataDao: ModelMetadataDao? = null,
    private val orchestrator: AgentOrchestrator? = null
) : ViewModel() {

    private val appContext = context.applicationContext
    private val application = appContext as UnoOneApplication
    private val modelManager = ModelManager(appContext, modelMetadataDao)
    private val brainSelfTest = orchestrator?.let { BrainSelfTest(it, modelManager) }
    private val workManager = WorkManager.getInstance(appContext)

    data class ModelRow(
        val id: String,
        val folder: String,
        val type: String,
        val version: String,
        val present: Boolean,
        val healthy: Boolean,
        val verified: Boolean,
        val sizeMb: Long,
        val backend: String,
        val minRamMb: Int,
        val language: String,
        val sha256Preview: String,
        val healthMessage: String,
        /** A sealed-but-not-active bundle exists for this id. */
        val staged: Boolean = false,
        /** Three honest states: Qualified / Works here / Unknown. Unknown is NOT refused. */
        val evidence: LoadAdmission.EvidenceState = LoadAdmission.EvidenceState.UNKNOWN,
        val evidenceLabel: String = ""
    )

    data class BrainStatusRow(
        val manifestId: String,
        val displayName: String,
        val isDeviceVerified: Boolean,
        val minimumRamMb: Int,
        val recommendedRamMb: Int,
        val installed: Boolean,
        val isLoaded: Boolean,
        val backend: String,
        val lastLoadError: String,
        val description: String,
        val runtime: String,
        val artifactSummary: String,
        val runtimeStatus: String,
        val evidence: LoadAdmission.EvidenceState = LoadAdmission.EvidenceState.UNKNOWN,
        val evidenceLabel: String = "",
        val lastReceipt: String = ""
    )

    data class InstallProgress(
        val modelId: String,
        val file: String,
        val fileIndex: Int,
        val totalFiles: Int,
        val percent: Int,
        val active: Boolean,
        val message: String
    )

    private val _rows = MutableStateFlow<List<ModelRow>>(emptyList())
    val rows: StateFlow<List<ModelRow>> = _rows.asStateFlow()

    private val _profiles = MutableStateFlow<List<BrainStatusRow>>(emptyList())
    val profiles: StateFlow<List<BrainStatusRow>> = _profiles.asStateFlow()

    private val _brainStatus = MutableStateFlow<BrainStatusRow?>(null)
    val brainStatus: StateFlow<BrainStatusRow?> = _brainStatus.asStateFlow()

    private val _selfTest = MutableStateFlow<BrainSelfTestResult?>(null)
    val selfTest: StateFlow<BrainSelfTestResult?> = _selfTest.asStateFlow()

    private val _brainBusy = MutableStateFlow(false)
    val brainBusy: StateFlow<Boolean> = _brainBusy.asStateFlow()

    private val _verifying = MutableStateFlow(false)
    val verifying: StateFlow<Boolean> = _verifying.asStateFlow()

    private val _progress = MutableStateFlow<InstallProgress?>(null)
    val progress: StateFlow<InstallProgress?> = _progress.asStateFlow()

    private val _storageUsageMb = MutableStateFlow(0L)
    val storageUsageMb: StateFlow<Long> = _storageUsageMb.asStateFlow()

    private val _resultMessage = MutableStateFlow<String?>(null)
    val resultMessage: StateFlow<String?> = _resultMessage.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _pendingExperimentalSelection = MutableStateFlow<String?>(null)
    val pendingExperimentalSelection: StateFlow<String?> = _pendingExperimentalSelection.asStateFlow()

    fun dismissExperimentalSelection() { _pendingExperimentalSelection.value = null }
    fun confirmExperimentalSelection() {
        val id = _pendingExperimentalSelection.value ?: return
        _pendingExperimentalSelection.value = null
        selectBrain(id, experimentalConsent = true)
    }

    private val _pendingMeteredInstall = MutableStateFlow<String?>(null)
    val pendingMeteredInstall: StateFlow<String?> = _pendingMeteredInstall.asStateFlow()

    private val downloadObserver = Observer<List<WorkInfo>> { infos ->
        val active = infos.lastOrNull { !it.state.isFinished }
        val latest = active ?: infos.lastOrNull()
        _busy.value = active != null
        if (latest == null) return@Observer
        val modelId = latest.progress.getString(ModelDownloadWorker.KEY_MODEL_ID)
            ?: latest.outputData.getString(ModelDownloadWorker.KEY_MODEL_ID)
            ?: latest.tags.firstOrNull { it.startsWith(ModelDownloadWorker.MODEL_TAG_PREFIX) }
                ?.removePrefix(ModelDownloadWorker.MODEL_TAG_PREFIX)
            ?: "model"
        when (latest.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                _progress.value = InstallProgress(modelId, "", 0, 1, 0, true,
                    "Queued — starts as soon as the network gate allows and any retry backoff ends")
            }
            WorkInfo.State.RUNNING -> {
                val percent = latest.progress.getInt(ModelDownloadWorker.KEY_PERCENT, 0)
                val file = latest.progress.getString(ModelDownloadWorker.KEY_FILE).orEmpty()
                val fileIndex = latest.progress.getInt(ModelDownloadWorker.KEY_FILE_INDEX, 0)
                val totalFiles = latest.progress.getInt(ModelDownloadWorker.KEY_TOTAL_FILES, 1)
                _progress.value = InstallProgress(
                    modelId, file, fileIndex, totalFiles, percent, true,
                    "Downloading $file ($percent%) — file ${fileIndex + 1}/$totalFiles"
                )
            }
            WorkInfo.State.SUCCEEDED -> {
                _progress.value = null
                _resultMessage.value = "Staged: $modelId — use Verify & activate explicitly; existing bundle remains on disk."
                refresh()
            }
            WorkInfo.State.FAILED -> {
                _progress.value = null
                // 2026-11-14 one-brain cure: WorkManager replays historical finished rows on every
                // app start, so a FAILED download from an old attempt kept contradicting a brain
                // that is actually installed and running ("install failed" with the model loaded).
                // Before reporting failure, check reality on disk/runtime; if the model is already
                // present-or-active, name the stale row honestly instead of a bare failure.
                viewModelScope.launch(Dispatchers.IO) {
                    val spec = BrainModelRegistry.byManifestId(modelId)
                    val installedNow = runCatching {
                        spec != null && modelManager.resolveBrainLoadPath(spec) != null
                    }.getOrDefault(false)
                    val loadedNow = orchestrator?.loadedBrainProfile()?.manifestId == modelId
                    val errorText = latest.outputData.getString(ModelDownloadWorker.KEY_ERROR) ?: "unknown error"
                    _resultMessage.value = if (installedNow || loadedNow) {
                        "An earlier download attempt failed ($errorText) and is obsolete — $modelId is installed and running now."
                    } else {
                        "Install failed: $errorText"
                    }
                }
            }
            WorkInfo.State.CANCELLED -> {
                _progress.value = null
                _resultMessage.value = "Download cancelled; partial data kept for resume."
            }
        }
    }

    private val _activation = MutableStateFlow<StagedActivation.State?>(null)
    /** Download → Staged → Verifying → Active (or Failed with the previous model retained). */
    val activation: StateFlow<StagedActivation.State?> = _activation.asStateFlow()
    fun dismissActivation() { _activation.value = null }

    /**
     * Production caller of `activateStaged`: real native load of the staged bundle, bounded real
     * smoke generation, then the atomic pointer switch. Failure keeps the old active bundle and the
     * previously resident model; the reason is shown, never hidden behind "Staged".
     */
    fun activateStaged(modelId: String) {
        if (_brainBusy.value) { _resultMessage.value = "Brain is busy; activation deferred."; return }
        val spec = BrainModelRegistry.byManifestId(modelId)
        if (spec == null) {
            _activation.value = StagedActivation.State(modelId, StagedActivation.Phase.STAGED,
                "Staged. Speech packs activate through Offline Languages; no native brain smoke applies.")
            return
        }
        val runtime = orchestrator
        if (runtime == null) {
            _activation.value = StagedActivation.State(modelId, StagedActivation.Phase.STAGED, "Staged; native runtime unavailable in this screen.")
            return
        }
        if (!application.brainProviderPreferences.hasConsent(spec)) {
            _pendingExperimentalSelection.value = spec.manifestId
            _activation.value = StagedActivation.State(modelId, StagedActivation.Phase.STAGED, "Staged; experimental consent required before the native smoke.")
            return
        }
        if (!application.isSelectedBrain(modelId)) {
            _resultMessage.value = "Select ${spec.displayName} before explicitly activating its staged bundle."
            return
        }
        val selection = try { application.captureBrainSelection(spec) }
            catch (_: Exception) { _resultMessage.value = "Selection changed; retry activation."; return }
        _brainBusy.value = true
        viewModelScope.launch {
            try {
                val state = withContext(Dispatchers.IO) {
                    // Deadline is outside the exact-Job model lease, never a nested smoke child.
                    kotlinx.coroutines.withTimeout(120_000L) {
                        com.unoone.agent.task.ModelTransitions.run {
                            val bundle = modelManager.stagedBundle(modelId)
                                ?: return@run StagedActivation.State(modelId, StagedActivation.Phase.FAILED, "No sealed staged bundle found.")
                            val port = NativeBrainPort(runtime, spec, memoryReader = modelManager::availableRamNow,
                                selectionIsCurrent = { application.isBrainSelectionCurrent(selection) },
                                transactionOwnsDeadline = true)
                            StagedActivation.run(bundle, port,
                                resolveLoadPath = { root: File -> modelManager.loadPathWithin(root, spec) },
                                record = { r -> modelManager.recordNativeLoad(modelId, r.outcome, "ACTIVATION", r.reason,
                                    r.backend, r.loadMs, r.smokeMs, r.smokeTokens,
                                    availableRamBytesAfter = r.availableRamBytesAfter,
                                    availableRamBytesBefore = r.availableRamBytesBefore, smokeProbes = r.smokeProbes) },
                                activate = { staged, loader -> modelManager.activateStaged(staged, loader) },
                                onState = { _activation.value = it })
                        }
                    }
                }
                _activation.value = state
                _resultMessage.value = "${spec.displayName}: ${state.phase} — ${state.detail}"
                refresh()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                runtime.cancelLlmInference("activation cancelled")
                _resultMessage.value = "Activation cancelled; bundle retained on disk. See cleanup/restore status; runtime restoration is not assumed."
                throw cancel
            } catch (failure: Exception) {
                _resultMessage.value = "Activation failed: ${failure.message}; runtime restoration is not assumed."
            } finally { _brainBusy.value = false }
        }
    }

    init {
        workManager.getWorkInfosByTagLiveData(ModelDownloadWorker.TAG).observeForever(downloadObserver)
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _rows.value = withContext(Dispatchers.IO) { buildRows() }
            val selected = application.resolveSelectedBrain()
            _profiles.value = withContext(Dispatchers.IO) { BrainModelRegistry.all.map { buildBrainStatus(it) } }
            _brainStatus.value = _profiles.value.first { it.manifestId == selected.manifestId }
            _storageUsageMb.value = withContext(Dispatchers.IO) { modelManager.getStorageUsageMb() }
            // Never automatically activate a staged download or retry expired risk consent.
            withContext(Dispatchers.IO) { cleanStalePartials() }
        }
    }

    /** Remove stale staging debris (partial-<identity> stop remnants) for models whose sealed
     * bundle already verified and that have no live download work. cleanupPartial only ever
     * deletes the partial stage — sealed bundles and the active pointer are never touched, and a
     * paused/resumable transfer keeps its .part because unfinished work is excluded first. */
    private fun cleanStalePartials() {
        val liveModelIds = runCatching { workManager.getWorkInfosByTag(ModelDownloadWorker.TAG).get() }
            .getOrDefault(emptyList())
            .filter { !it.state.isFinished }
            .flatMap { it.tags }
            .filter { it.startsWith(ModelDownloadWorker.MODEL_TAG_PREFIX) }
            .map { it.removePrefix(ModelDownloadWorker.MODEL_TAG_PREFIX) }
            .toSet()
        _rows.value.filter { it.staged && it.id !in liveModelIds }
            .forEach { row -> runCatching { modelManager.cleanupPartial(row.id) } }
    }

    private val _pendingDeviceCheck = MutableStateFlow<com.unoone.agent.modelmanager.AndroidModelAdmission.Check?>(null)
    val pendingDeviceCheck = _pendingDeviceCheck.asStateFlow()
    var pendingLoadCheck = false
        private set
    private var expressAwaitingConsent: String? = null
    fun dismissDeviceCheck() {
        _pendingDeviceCheck.value = null
        pendingLoadCheck = false
        expressAwaitingConsent = null
    }
    fun installModel(id: String) {
        if (_busy.value) return
        viewModelScope.launch {
            dismissDeviceCheck()
            _pendingDeviceCheck.value = withContext(Dispatchers.IO) { runCatching { modelManager.deviceCheck(id) }.getOrNull() }
            if (_pendingDeviceCheck.value == null) _resultMessage.value = "Device Check unavailable; download paused."
        }
    }
    fun confirmDeviceCheck() {
        val check = _pendingDeviceCheck.value ?: return
        val id = check.profile.modelId
        _pendingDeviceCheck.value = null
        // Downloads stage to local storage only and must not be blocked by a memory ESTIMATE
        // (the activation lane re-applies the full load admission with real receipts).
        val gate = if (pendingLoadCheck) check.physicalPreview else check.downloadPreview
        if (!gate.allowed) { _resultMessage.value = setupGuidance(gate.reason).message; return }
        if (pendingLoadCheck) {
            pendingLoadCheck = false
            if (modelManager.approveManualInstall(id, false)) {
                if (expressAwaitingConsent == id) {
                    expressAwaitingConsent = null
                    _express.value = ExpressState(id, true, "Activating (verifying + local smoke test)…")
                    viewModelScope.launch { finishExpressActivation(id) }
                } else loadBrain()
            } else _resultMessage.value = "Risk policy not saved; load paused."
            return
        }
        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (connectivity.isActiveNetworkMetered) { _pendingMeteredInstall.value = id; return }
        if (!modelManager.approveManualInstall(id, false)) { _resultMessage.value = "Risk policy not saved; paused."; return }
        viewModelScope.launch { enqueueModelInstall(id, allowMetered = false) }
    }

    fun confirmMeteredInstall() {
        val id = _pendingMeteredInstall.value ?: return
        _pendingMeteredInstall.value = null
        if (!modelManager.approveManualInstall(id, true)) { _resultMessage.value = "Risk policy not saved; paused."; return }
        viewModelScope.launch { enqueueModelInstall(id, allowMetered = true) }
    }

    fun dismissMeteredInstall() {
        _pendingMeteredInstall.value = null
        _resultMessage.value = "Download not started. Connect to Wi-Fi and try again."
    }

    // ---- Express setup: detect → (one consent) → download → activate, no intermediate cards ----
    // Satisfies the deliberate "never automatically activate a staged download" rule with a single
    // explicit user tap: that tap IS the consent for selection, download and native activation.
    data class ExpressState(
        val modelId: String,
        val running: Boolean,
        val phase: String,
        val percent: Int = 0,
        val meteredAsk: Boolean = false,
        val done: Boolean = false,
        val failed: Boolean = false,
        val incompatible: Boolean = false
    )

    private val _express = MutableStateFlow<ExpressState?>(null)
    val express: StateFlow<ExpressState?> = _express.asStateFlow()
    fun dismissExpressSetup() { if (_express.value?.running != true) _express.value = null }

    /** The detected default brain; set from the current Device Check during express. */
    private val _expressDefault = MutableStateFlow<String?>(null)
    val expressDefault: StateFlow<String?> = _expressDefault.asStateFlow()

    /** Auto-detection pass: runs the same DeviceCheck the manual lane shows as a card, silently,
     * purely to learn whether the recommended brain is runnable here — no consent is collected. */
    fun detectExpressSetup() {
        if (_express.value?.running == true) return
        viewModelScope.launch {
            val id = BrainModelRegistry.defaultProfile.manifestId
            _expressDefault.value = id
        }
    }

    // Persist only the ID of an explicitly approved default setup. A manual download,
    // historical worker or unrelated stage is never authorization to start the model.
    private val setupPrefs by lazy { appContext.getSharedPreferences("smartdeploy-v1", Context.MODE_PRIVATE) }

    init {
        viewModelScope.launch {
            val modelId = BrainModelRegistry.defaultProfile.manifestId
            val pending = withContext(Dispatchers.IO) {
                runCatching {
                    val id = setupPrefs.getString(modelId, null) ?: return@runCatching null
                    workManager.getWorkInfoById(java.util.UUID.fromString(id)).get()
                }.getOrNull()
            } ?: return@launch
            if (_express.value != null || !AgentRuntimeGate.isEnabled() ||
                ModelDownloadWorker.MODEL_TAG_PREFIX + modelId !in pending.tags ||
                application.resolveSelectedBrain().manifestId != modelId ||
                pending.state in setOf(WorkInfo.State.FAILED, WorkInfo.State.CANCELLED)) return@launch
            if (_express.value != null || _brainBusy.value) return@launch
            _express.value = ExpressState(modelId, true, "Resuming setup…")
            followSetup(modelId, pending.id)
        }
    }

    /** Explicitly attach to a transfer started in an older app, never queue a second writer. */
    fun finishRunningSetup() {
        val modelId = BrainModelRegistry.defaultProfile.manifestId
        if (_express.value?.running == true) return
        _express.value = ExpressState(modelId, true, "Checking the current download…")
        viewModelScope.launch {
            val active = withContext(Dispatchers.IO) {
                runCatching {
                    workManager.getWorkInfosForUniqueWork(ModelDownloadWorker.UNIQUE_WORK).get()
                        .singleOrNull { !it.state.isFinished && ModelDownloadWorker.MODEL_TAG_PREFIX + modelId in it.tags }
                }.getOrNull()
            }
            if (active == null) {
                _express.value = null
                refresh()
                return@launch
            }
            rememberSetup(modelId, active.id)
            followSetup(modelId, active.id)
        }
    }

    private suspend fun rememberSetup(modelId: String, id: java.util.UUID) {
        if (modelId == BrainModelRegistry.defaultProfile.manifestId) withContext(Dispatchers.IO) {
            setupPrefs.edit().putString(modelId, id.toString()).commit()
        }
    }

    fun startExpressSetup(modelId: String) {
        if (_express.value?.running == true) return
        if (_busy.value) {
            _express.value = ExpressState(modelId, false, "A download is already running. Check its progress in Model status.", failed = true)
            return
        }
        _expressDefault.value = modelId
        viewModelScope.launch {
            _express.value = ExpressState(modelId, true, "Checking this device…")
            // Completed downloads need load admission, even when offline or low on free disk.
            val staged = withContext(Dispatchers.IO) { runCatching { modelManager.stagedBundle(modelId) }.getOrNull() }
            if (staged != null) {
                val admission = withContext(Dispatchers.IO) { modelManager.beforeNativeLoad(modelId) }
                if (admission != null) requestLoadConsent(modelId, admission)
                else finishExpressActivation(modelId)
                return@launch
            }
            val check = withContext(Dispatchers.IO) { runCatching { modelManager.deviceCheck(modelId) }.getOrNull() }
            if (check == null) {
                _express.value = ExpressState(modelId, false, "Device Check unavailable; download paused.", failed = true)
                return@launch
            }
            val gate = check.downloadPreview
            val block = automaticSetupBlock(gate.allowed, gate.reason,
                check.probe.totalRam.measured(), check.profile.minimumTotalRam)
            if (block != null) {
                _express.value = ExpressState(modelId, false, block.message, failed = true, incompatible = block.incompatible)
                return@launch
            }
            val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (connectivity.isActiveNetworkMetered) {
                // Never burn mobile data silently; the second tap approves the 2+ GB transfer.
                _express.value = ExpressState(modelId, false, "This connection is metered. Allow a download of about 2.6 GB?", meteredAsk = true)
                return@launch
            }
            expressDownloadAndActivate(modelId, allowMetered = false)
        }
    }

    fun confirmExpressMetered() {
        val current = _express.value?.takeIf { it.meteredAsk && !it.running } ?: return
        if (_busy.value) return
        val id = current.modelId
        _express.value = ExpressState(id, true, "Checking download…")
        viewModelScope.launch { expressDownloadAndActivate(id, allowMetered = true) }
    }

    private suspend fun expressDownloadAndActivate(modelId: String, allowMetered: Boolean) {
        _express.value = ExpressState(modelId, true, "Queuing the download…")
        if (!modelManager.approveManualInstall(modelId, allowMetered)) {
            _express.value = ExpressState(modelId, false, "Risk policy not saved; download paused.", failed = true)
            return
        }
        val requestId = enqueueModelInstall(modelId, allowMetered)
        if (requestId == null) {
            _express.value = ExpressState(modelId, false, _resultMessage.value ?: "Download paused.", failed = true)
            return
        }
        rememberSetup(modelId, requestId)
        followSetup(modelId, requestId)
    }

    private suspend fun followSetup(modelId: String, requestId: java.util.UUID) {
        val result = awaitInstallOutcome(modelId, requestId)
        val bundleId = result?.outputData?.getString(ModelDownloadWorker.KEY_BUNDLE_ID)
        withContext(Dispatchers.IO) {
            if (setupPrefs.getString(modelId, null) == requestId.toString()) setupPrefs.edit().remove(modelId).commit()
        }
        when (result?.state) {
            WorkInfo.State.SUCCEEDED -> { /* continue to activation below */ }
            WorkInfo.State.CANCELLED -> {
                _express.value = ExpressState(modelId, false, "Download cancelled; partial data kept — tap Resume setup to continue.", failed = true)
                return
            }
            else -> {
                _express.value = ExpressState(modelId, false,
                    "Download failed: ${_resultMessage.value ?: "network error"}; partial data kept — tap Resume setup to continue.", failed = true)
                return
            }
        }
        if (bundleId.isNullOrBlank() || !AgentRuntimeGate.isEnabled() ||
            result.outputData.getString(ModelDownloadWorker.KEY_MODEL_ID) != modelId) {
            _express.value = ExpressState(modelId, false, "Check the download in Model status.", failed = true)
            return
        }
        _express.value = ExpressState(modelId, true, "Checking the downloaded files…")
        val sealed = com.unoone.agent.smartdeploy.awaitVerifiedStage {
            withContext(Dispatchers.IO) { modelManager.stagedBundle(modelId)?.bundleId == bundleId }
        }
        if (!sealed) {
            _express.value = ExpressState(modelId, false, "Bundle did not seal after download; see Models screen.", failed = true)
            return
        }
        if (!AgentRuntimeGate.isEnabled() || application.resolveSelectedBrain().manifestId != modelId) {
            _express.value = ExpressState(modelId, false, "Model selection changed. Review the download in Model status.", failed = true)
            return
        }
        finishExpressActivation(modelId)
    }

    /** One explicit approval through the same Device Check the Models screen uses. */
    private fun requestLoadConsent(modelId: String, reason: String) {
        expressAwaitingConsent = modelId
        pendingLoadCheck = true
        _pendingDeviceCheck.value = runCatching { modelManager.deviceCheck(modelId, loading = true) }.getOrNull()
        val text = com.unoone.agent.core.modeladmission.LoadReason.human(reason)
        _express.value = ExpressState(modelId, false, text, failed = true)
        _resultMessage.value = text
    }

    /** One-tap select + native activation + outcome mirroring, shared by the fresh-download and
     * reclaimed-bundle express paths (P1.9). The activation lane publishes its own state via
     * `activation`; this mirrors the outcome into express. */
    private suspend fun finishExpressActivation(modelId: String) {
        // Select with the same one-tap consent (covers experimental models), then activate.
        val spec = BrainModelRegistry.byManifestId(modelId)
        if (spec != null && !application.isSelectedBrain(modelId)) {
            val selectResult = application.selectBrainProfile(spec, experimentalConsent = true)
            if (selectResult is Result.Error) {
                _express.value = ExpressState(modelId, false, "Activation paused: ${selectResult.message}", failed = true)
                return
            }
        }
        _express.value = ExpressState(modelId, true, "Activating (verifying + local smoke test)…")
        if (_brainBusy.value) {
            _express.value = ExpressState(modelId, false, "Model is busy. Wait for it to finish, then try again.", failed = true)
            return
        }
        // A previous attempt's terminal signal must never complete a new activation.
        _activation.value = null
        activateStaged(modelId)
        // The activation lane publishes its own state via `activation`; mirror the outcome.
        var waitedMs = 0L
        while (waitedMs < 180_000L) {
            if (!_brainBusy.value && _activation.value?.phase !in listOf(StagedActivation.Phase.ACTIVE, StagedActivation.Phase.FAILED)) {
                _express.value = ExpressState(modelId, false, _resultMessage.value ?: _activation.value?.detail ?: "Model setup paused.", failed = true)
                return
            }
            when (_activation.value?.let { it.modelId == modelId && it.phase != StagedActivation.Phase.STAGED }) {
                true -> { /* a transitional or terminal state has arrived */ }
                null, false -> { delay(1_000); waitedMs += 1_000; continue }
            }
            val state = _activation.value
            if (state != null && state.modelId == modelId) {
                when (state.phase) {
                    StagedActivation.Phase.ACTIVE -> {
                        _express.value = ExpressState(modelId, false, "${spec?.displayName ?: modelId} is installed, verified and active.", done = true)
                        refresh()
                        return
                    }
                    StagedActivation.Phase.FAILED -> {
                        _express.value = ExpressState(modelId, false,
                            "Activation failed: ${com.unoone.agent.core.modeladmission.LoadReason.humanDetail(state.detail)}", failed = true)
                        refresh()
                        return
                    }
                    else -> { /* VERIFYING — keep waiting */ }
                }
            }
            delay(1_000); waitedMs += 1_000
        }
        _express.value = ExpressState(modelId, false, "Activation is still verifying; check the status card.", failed = true)
    }

    /** Only the request just enqueued can advance this download into activation. */
    private suspend fun awaitInstallOutcome(modelId: String, id: java.util.UUID): WorkInfo? {
        // Slow Wi-Fi can take more than 45 minutes. Stay with the actual worker.
        while (true) {
            delay(1_000)
            val info = withContext(Dispatchers.IO) {
                runCatching { workManager.getWorkInfoById(id).get() }.getOrNull()
            } ?: return null
            if (info.state.isFinished) {
                if (info.state == WorkInfo.State.FAILED) {
                    _resultMessage.value = info.outputData.getString(ModelDownloadWorker.KEY_ERROR) ?: "Transfer stopped"
                }
                return info
            }
            if (info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.BLOCKED) {
                val message = if (info.runAttemptCount == 0) "Waiting for a suitable connection…" else "Transfer interrupted. Waiting to resume…"
                _express.value = _express.value?.copy(phase = message)
                continue
            }
            val percent = info.progress.getInt(ModelDownloadWorker.KEY_PERCENT, -1)
            val current = _express.value
            if (current?.modelId == modelId && percent in 0..100) {
                val mb = info.progress.getLong(ModelDownloadWorker.KEY_DOWNLOADED, 0L) / 1_000_000
                val total = info.progress.getLong(ModelDownloadWorker.KEY_TOTAL, 0L) / 1_000_000
                val phase = if (percent == 100) "Checking the downloaded file…"
                    else if (total > 0) "Downloading · $mb of $total MB" else "Downloading…"
                _express.value = current.copy(percent = percent, phase = phase)
            }
        }
    }

    fun cancelInstall() {
        _progress.value?.modelId?.let { runCatching { modelManager.revokeManualInstall(it) } }
        workManager.cancelUniqueWork(ModelDownloadWorker.UNIQUE_WORK)
    }

    private suspend fun enqueueModelInstall(id: String, allowMetered: Boolean): java.util.UUID? {
        val decision = withContext(Dispatchers.IO) { runCatching { modelManager.deviceCheck(id).decisionDownload }.getOrNull() }
        if (decision?.allowed != true) { _resultMessage.value = "Download paused: ${decision?.reason ?: "unknown probe"}"; return null }
        _resultMessage.value = null
        // The transfer is resumable (.part + HTTP Range), so replacing stale work is cheap —
        // and it resets the retry budget, ending a backoff-stalled transfer on the next tap.
        // A RUNNING worker is never replaced: two writers appending the same .part file
        // would corrupt the pending staging bytes.
        val live = withContext(Dispatchers.IO) {
            runCatching { workManager.getWorkInfosForUniqueWork(ModelDownloadWorker.UNIQUE_WORK).get() }
                .getOrNull()?.firstOrNull { !it.state.isFinished }
        }
        if (live?.state == WorkInfo.State.RUNNING) {
            _resultMessage.value = "Download already running."
            return null
        }
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(
                ModelDownloadWorker.KEY_MODEL_ID to id,
                ModelDownloadWorker.KEY_ALLOW_METERED to allowMetered
            ))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED)
                    .build()
            )
            // EXPONENTIAL backoff let a long-lived 2.6 GB transfer that survives a dozen
            // system stops park its next attempt 21+ minutes out (30s x 2^attempts) with
            // the .part frozen at ~95% while the transfer was one resume from done.
            // LINEAR keeps each wait at 30s x attempts — capped near 4-6 min by the
            // MAX_STOP_RESUMES/MAX_TRANSIENT_ATTEMPTS budgets — and every attempt resumes
            // from the retained .part, so waiting minutes is never buying correctness.
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .addTag(ModelDownloadWorker.TAG)
            .addTag("${ModelDownloadWorker.MODEL_TAG_PREFIX}$id")
            .build()
        return try {
            withContext(Dispatchers.IO) {
                workManager.enqueueUniqueWork(
                    ModelDownloadWorker.UNIQUE_WORK, ExistingWorkPolicy.REPLACE, request
                ).result.get()
            }
            request.id
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            _resultMessage.value = "Could not queue the download. Reopen Model status and retry."
            null
        }
    }

    fun uninstallModel(id: String) {
        if (_busy.value) return
        _busy.value = true
        _resultMessage.value = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { modelManager.uninstallModel(id) }
                _resultMessage.value = "Uninstalled: $id"
                refresh()
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) { _resultMessage.value = "Retained: ${failure.message ?: "model files are in use"}" }
            finally { _busy.value = false }
        }
    }

    fun selectBrain(manifestId: String, experimentalConsent: Boolean = false) {
        if (_brainBusy.value || _verifying.value) return
        val spec = BrainModelRegistry.byManifestId(manifestId) ?: return
        if (spec.experimentalConsent() != BrainExperimentalConsent.NONE && !experimentalConsent) {
            _pendingExperimentalSelection.value = manifestId
            return
        }
        _brainBusy.value = true
        viewModelScope.launch {
            val result = application.selectBrainProfile(spec, experimentalConsent)
            _brainBusy.value = false
            _selfTest.value = null
            _resultMessage.value = when (result) {
                is Result.Success -> "Selected ${spec.displayName}. Load it explicitly; other profiles are retained."
                is Result.Error -> result.message
            }
            refresh()
        }
    }

    fun loadBrain() {
        if (_brainBusy.value) return
        val spec = _brainStatus.value?.manifestId?.let(BrainModelRegistry::byManifestId) ?: return
        if (!application.brainProviderPreferences.hasConsent(spec)) {
            _pendingExperimentalSelection.value = spec.manifestId
            return
        }
        val admissionError = modelManager.beforeNativeLoad(spec.manifestId)
        if (admissionError != null) {
            expressAwaitingConsent = null
            pendingLoadCheck = true
            _pendingDeviceCheck.value = runCatching { modelManager.deviceCheck(spec.manifestId, loading = true) }.getOrNull()
            _resultMessage.value = "Load paused: $admissionError"
            return
        }
        if (orchestrator == null) {
            _resultMessage.value = "${spec.displayName} will load automatically when the app starts and the artifact is healthy."
            return
        }
        // Bind before path verification AND before waiting for the process model lease.
        val selection = try { application.captureBrainSelection(spec) }
        catch (changed: IllegalStateException) { _resultMessage.value = changed.message; refresh(); return }
        _brainBusy.value = true
        _resultMessage.value = null
        viewModelScope.launch {
            try {
                val path = withContext(Dispatchers.IO) { modelManager.resolveBrainLoadPath(spec) }
                if (path == null) {
                    _brainBusy.value = false
                    _resultMessage.value = "${spec.displayName} is not installed. Add the integrity-verified artifact first."
                    refresh()
                    return@launch
                }
                appContext.owlLoadAdmissionError(spec)?.let {
                    _brainBusy.value = false
                    _resultMessage.value = it
                    return@launch
                }
                val result = withContext(Dispatchers.IO) {
                    val fresh = modelManager.beforeNativeLoad(spec.manifestId, LoadAdmission.Purpose.EXPLICIT_LOAD)
                    if (fresh != null) Result.Error("Load paused: $fresh")
                    else NativeBrainPort.loadAndRecord(orchestrator, modelManager, spec, path, lane = "EXPLICIT_LOAD", selection = selection)
                }
                _brainBusy.value = false
                _resultMessage.value = if (result is Result.Success) {
                    if (application.isBrainSelectionCurrent(selection) && orchestrator.loadedBrainPath() == path &&
                        orchestrator.loadedBrainProfile() == spec) {
                        "${spec.displayName} loaded on ${orchestrator.loadedBrainBackend()}."
                    } else "Load transaction finished; selection or runtime changed before display. Refreshing current status."
                } else {
                    "${spec.displayName} failed to load: ${(result as? Result.Error)?.message}"
                }
                refresh()
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (failure: Exception) {
                _resultMessage.value = "Load refused or revoked: ${failure.message}"
                refresh()
            } finally { _brainBusy.value = false }
        }
    }

    fun runBrainSelfTest() {
        val selected = _brainStatus.value?.manifestId?.let(BrainModelRegistry::byManifestId) ?: return
        if (!application.brainProviderPreferences.hasConsent(selected)) {
            _pendingExperimentalSelection.value = selected.manifestId
            return
        }
        val test = brainSelfTest
        if (test == null || _brainBusy.value) return
        val spec = _brainStatus.value?.manifestId?.let(BrainModelRegistry::byManifestId) ?: return
        _brainBusy.value = true
        _resultMessage.value = null
        _selfTest.value = null
        val selection = try { application.captureBrainSelection(spec) }
            catch (_: Exception) { _brainBusy.value = false; _resultMessage.value = "Selection changed; retry self-test."; return }
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    check(modelManager.beforeNativeLoad(spec.manifestId) == null) { "Fresh Device Check denied self-test load" }
                    val outcome = if (spec.supports(com.unoone.agent.core.model.BrainCapability.DEVICE_CONTROL))
                        checkNotNull(orchestrator) { "Device-control runtime unavailable" }.runOwlSelfTest(spec)
                    else test.run(spec)
                    // A self-test is a real native load + real generation: record it as device evidence.
                    if (outcome.installed) modelManager.recordNativeLoad(spec.manifestId,
                        if (outcome.loaded && outcome.toolAccepted) NativeLoadReceipt.Outcome.PASSED else NativeLoadReceipt.Outcome.FAILED,
                        lane = "SELF_TEST",
                        reason = when { !outcome.loaded -> "BAD_LOAD:${outcome.loadError}"; !outcome.toolAccepted -> "BAD_SMOKE:probes rejected"; else -> "" },
                        backend = outcome.backend, loadMs = outcome.elapsedMs, smokeProbes = outcome.probes.count { it.passed })
                    outcome
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { _resultMessage.value = "Self-test unavailable: load the selected brain and ensure no exclusive mode is active."; return@launch }
            finally { _brainBusy.value = false }
            _selfTest.value = result
            _brainBusy.value = false
            _resultMessage.value = result.message
            refresh()
        }
    }

    fun verifyBrainArtifact() {
        if (_brainBusy.value || _verifying.value) return
        val spec = _brainStatus.value?.manifestId?.let(BrainModelRegistry::byManifestId) ?: return
        _verifying.value = true
        _resultMessage.value = "Verifying the complete ${spec.displayName} artifact set…"
        viewModelScope.launch {
            val health = withContext(Dispatchers.IO) {
                modelManager.verifyLlmArtifact(spec)
            }
            _verifying.value = false
            _resultMessage.value = if (health.verified) {
                "${spec.displayName} size and SHA-256 are verified."
            } else {
                "${spec.displayName} verification failed: ${health.message}"
            }
            refresh()
        }
    }

    fun consumeResultMessage() {
        _resultMessage.value = null
    }

    override fun onCleared() {
        workManager.getWorkInfosByTagLiveData(ModelDownloadWorker.TAG).removeObserver(downloadObserver)
        super.onCleared()
    }

    private suspend fun buildRows(): List<ModelRow> {
        val manifest = modelManager.loadManifest()
        val statuses = modelManager.detectModels().associateBy { it.name }
        return manifest.models.map { descriptor ->
            val status = statuses[descriptor.folder]
            val health = modelManager.modelHealth(descriptor.id)
            val staged = modelManager.stagedBundle(descriptor.id)?.takeIf { modelManager.stagedNotActive(descriptor.id) }
            val evidence = modelManager.evidenceState(descriptor.id)
            ModelRow(
                id = descriptor.id,
                folder = descriptor.folder,
                type = descriptor.type.name,
                version = descriptor.version,
                present = status?.present == true,
                healthy = status?.present == true && health.healthy,
                verified = status?.present == true && health.verified,
                sizeMb = status?.sizeMb ?: 0L,
                backend = descriptor.backend.name,
                minRamMb = descriptor.minRamMb,
                language = descriptor.defaultLanguage,
                sha256Preview = descriptor.files.firstOrNull { it.sha256.isNotBlank() }
                    ?.sha256?.take(12)?.let { "$it…" } ?: "—",
                healthMessage = if (staged != null)
                    "Staged — not yet Active. Verify & activate runs a real native load + smoke; old bundle retained on disk; runtime rollback is checked. ${health.message}"
                    else health.message,
                staged = staged != null,
                evidence = evidence,
                evidenceLabel = evidenceLabel(evidence, modelManager.latestReceipt(descriptor.id))
            )
        }
    }

    private suspend fun buildBrainStatus(spec: BrainModelSpec): BrainStatusRow {
        val loaded = orchestrator?.loadedBrainProfile()
        val isLoaded = loaded?.manifestId == spec.manifestId
        val descriptor = modelManager.findModel(spec.manifestId)
        val bytes = descriptor?.files?.sumOf { it.sizeBytes } ?: 0L
        val evidence = modelManager.evidenceState(spec.manifestId)
        val receipt = modelManager.latestReceipt(spec.manifestId)
        return BrainStatusRow(
            manifestId = spec.manifestId,
            displayName = spec.displayName,
            isDeviceVerified = spec.isDeviceVerified,
            minimumRamMb = spec.minimumRamMb,
            recommendedRamMb = spec.recommendedRamMb,
            installed = modelManager.resolveBrainLoadPath(spec) != null,
            isLoaded = isLoaded,
            backend = if (isLoaded) orchestrator?.loadedBrainBackend().orEmpty() else "",
            lastLoadError = orchestrator?.lastBrainLoadError().orEmpty(),
            description = spec.description,
            runtime = when (spec.runtime) {
                BrainRuntime.LITERT_LM -> "LiteRT-LM"
                BrainRuntime.LLAMA_CPP -> "llama.cpp (experimental CPU; browser unsupported)"
            },
            artifactSummary = "${descriptor?.files?.size ?: 0} files · $bytes bytes (${bytes / 1_000_000} MB download)",
            runtimeStatus = if (isLoaded) "Loaded: ${orchestrator?.loadedBrainBackend().orEmpty()}. Load success is not physical-device qualification."
                else "Not loaded.",
            evidence = evidence,
            evidenceLabel = evidenceLabel(evidence, receipt),
            lastReceipt = receipt?.let { r ->
                "${r.outcome} ${r.lane} ${if (r.passed) "on ${r.backend}, load ${r.loadMs} ms, smoke ${r.smokeProbes} probes/${r.smokeMs} ms; tokens ${if (r.schemaVersion >= 2 && r.smokeTokens > 0) r.smokeTokens.toString() else "unmeasured"}" else r.reason}"
            }.orEmpty()
        )
    }

    private fun evidenceLabel(state: LoadAdmission.EvidenceState, receipt: NativeLoadReceipt?): String = when (state) {
        LoadAdmission.EvidenceState.QUALIFIED -> "Qualified — signed physical-device record"
        LoadAdmission.EvidenceState.WORKS_HERE -> "Works here — native load + smoke recorded on this device (unsigned)"
        LoadAdmission.EvidenceState.UNKNOWN ->
            if (receipt != null && !receipt.passed) "Unknown — last native attempt here failed (${receipt.reason}); not a policy refusal"
            else "Unknown — no load evidence on this device yet; unsigned is not refused"
    }
}
