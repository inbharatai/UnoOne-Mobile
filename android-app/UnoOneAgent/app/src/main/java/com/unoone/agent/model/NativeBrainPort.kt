package com.unoone.agent.model

import com.unoone.agent.AgentOrchestrator
import com.unoone.agent.core.model.BrainModelSpec
import com.unoone.agent.core.model.Result
import com.unoone.agent.core.modeladmission.NativeLoadReceipt
import com.unoone.agent.core.util.Logger
import com.unoone.agent.modelmanager.ModelManager
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * Production [StagedActivation.NativePort] over the existing LiteRT-LM / llama.cpp load path
 * in [AgentOrchestrator]. The smoke is a real bounded generation: one planning turn for Gemma
 * (`planLlmToolCall`, which parses an actual model response) or the synthetic Owl self-test probes.
 * It proves "this device loaded and generated with this exact artifact" — nothing more.
 */
class NativeBrainPort(
    private val orchestrator: AgentOrchestrator,
    private val spec: BrainModelSpec,
    private val smokeTimeoutMs: Long = SMOKE_TIMEOUT_MS,
    private val memoryReader: () -> Long? = { null },
    private val selectionIsCurrent: () -> Boolean = { true },
    private val transactionOwnsDeadline: Boolean = false,
    private val ordinarySelection: com.unoone.agent.core.task.ModelSelectionState.Snapshot<BrainModelSpec>? = null
) : StagedActivation.NativePort {
    private val generation = com.unoone.agent.core.runtime.GlobalTaskCancellation.generation
    override fun currentLoadedPath(): String? = orchestrator.loadedBrainPath()
    override fun availableRamNow(): Long? = memoryReader()
    override fun checkTransactionActive() {
        check(com.unoone.agent.core.runtime.AgentRuntimeGate.isEnabled() &&
            generation == com.unoone.agent.core.runtime.GlobalTaskCancellation.generation && selectionIsCurrent()) {
            "Activation revoked or selection changed"
        }
    }
    override fun snapshot(): StagedActivation.RuntimeSnapshot? {
        val path = orchestrator.loadedBrainPath() ?: return null
        val previousSpec = orchestrator.loadedBrainProfile() ?: return null
        val pin = requireNotNull(orchestrator.retainLoadedBrainArtifact()) { "Resident model has no verified artifact pin" }
        return StagedActivation.RuntimeSnapshot(path, previousSpec, orchestrator.loadedBrainBackend(), pin)
    }
    override fun isCandidateCurrent(path: String): Boolean = orchestrator.isPhoneBrainResident() &&
        orchestrator.loadedBrainPath() == path && orchestrator.loadedBrainProfile() == spec

    override suspend fun unloadCurrent(): Boolean = try {
        // Always request acknowledged close, including partial failed allocations/quarantine.
        orchestrator.unloadLlmModel()
    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
    catch (_: Exception) { false }

    override suspend fun load(path: String): StagedActivation.LoadOutcome = loadExact(path, spec,
        activationCandidate = transactionOwnsDeadline && ordinarySelection == null)

    override suspend fun restore(snapshot: StagedActivation.RuntimeSnapshot): StagedActivation.LoadOutcome {
        checkTransactionActive()
        val result = loadExact(snapshot.path, snapshot.spec, requiredBackend = snapshot.backend)
        if (result is StagedActivation.LoadOutcome.Loaded &&
            (orchestrator.loadedBrainPath() != snapshot.path || orchestrator.loadedBrainProfile() != snapshot.spec ||
                snapshot.backend.isNotBlank() && result.backend != snapshot.backend)) {
            val closed = unloadCurrent()
            return StagedActivation.LoadOutcome.Failed("Previous runtime contract/backend not restored; close acknowledged=$closed")
        }
        return result
    }

    private suspend fun loadExact(path: String, loadSpec: BrainModelSpec, activationCandidate: Boolean = false,
        requiredBackend: String? = null): StagedActivation.LoadOutcome {
        val result = runCatching {
            when {
                activationCandidate -> orchestrator.loadActivationCandidate(path, loadSpec, generation, ::checkTransactionActive)
                requiredBackend != null -> orchestrator.restoreLlmSnapshot(path, loadSpec, requiredBackend)
                else -> orchestrator.loadLlmModel(path, loadSpec, ordinarySelection ?: orchestrator.captureBrainSelection(loadSpec))
            }
        }
            .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; Result.Error(it.message ?: it.javaClass.simpleName, it) }
        return when (result) {
            is Result.Success -> if (orchestrator.isPhoneBrainResident() && orchestrator.loadedBrainPath() == path && orchestrator.loadedBrainProfile() == loadSpec)
                StagedActivation.LoadOutcome.Loaded(orchestrator.loadedBrainBackend().ifBlank { "unknown" })
                else StagedActivation.LoadOutcome.Failed("runtime returned success without the exact requested resident identity")
            is Result.Error -> StagedActivation.LoadOutcome.Failed(result.message, looksLikeOom(result.message) || looksLikeOom(orchestrator.lastBrainLoadError()))
        }
    }

    override suspend fun smoke(): StagedActivation.SmokeOutcome = try {
        runSmokeWithDeadline {
            if (spec.supports(com.unoone.agent.core.model.BrainCapability.DEVICE_CONTROL)) {
                val owl = orchestrator.runOwlSelfTest(spec)
                if (owl.loaded && owl.toolAccepted) StagedActivation.SmokeOutcome.Passed(detail = owl.message, probes = owl.probes.size)
                else StagedActivation.SmokeOutcome.Failed(owl.message)
            } else {
                when (val plan = orchestrator.planLlmToolCall(SMOKE_PROMPT)) {
                    is Result.Success -> StagedActivation.SmokeOutcome.Passed(detail = "tool ${plan.data.tool}", probes = 1)
                    is Result.Error -> StagedActivation.SmokeOutcome.Failed(plan.message)
                }
            }
        }
    } catch (timeout: TimeoutCancellationException) {
        orchestrator.cancelLlmInference("smoke timeout")
        if (transactionOwnsDeadline) throw timeout // enclosing transaction must perform owner cleanup
        StagedActivation.SmokeOutcome.Failed("smoke generation exceeded ${smokeTimeoutMs} ms")
    }

    // A timeout child inside an existing exact-Job lease is invalid. Staged callers install
    // their deadline BEFORE acquiring that lease and reuse this coroutine for smoke.
    private suspend fun runSmokeWithDeadline(block: suspend () -> StagedActivation.SmokeOutcome): StagedActivation.SmokeOutcome =
        if (transactionOwnsDeadline) block() else withTimeout(smokeTimeoutMs) { block() }

    companion object {
        const val SMOKE_TIMEOUT_MS = 45_000L
        /** Bypasses the rule-based parser so the model itself must answer. */
        const val SMOKE_PROMPT = "Open WhatsApp"

        fun looksLikeOom(message: String?): Boolean {
            val m = message?.lowercase() ?: return false
            return "outofmemory" in m || "out of memory" in m || "oom" in m || "failed to allocate" in m || "enomem" in m
        }

        /**
         * Shared explicit-load / boot-load helper: real load, bounded smoke, receipt. A failed smoke
         * leaves the model loaded (legacy behaviour) but records FAILED so the UI stays honest.
         */
        suspend fun loadAndRecord(
            orchestrator: AgentOrchestrator,
            modelManager: ModelManager,
            spec: BrainModelSpec,
            path: String,
            lane: String,
            smoke: Boolean = true,
            /** Boot smokes run under app-start contention; a failed boot smoke is logged, not recorded. */
            recordSmokeFailure: Boolean = true,
            selection: com.unoone.agent.core.task.ModelSelectionState.Snapshot<BrainModelSpec> = orchestrator.captureBrainSelection(spec),
            // A background transition or lock can happen while waiting for the model lease.
            beforeStart: (() -> Boolean)? = null
        ): Result<Unit> = withTimeout(ORDINARY_TRANSACTION_TIMEOUT_MS) {
            // Install deadline BEFORE the exact-Job lease. Hold selection/load/smoke/receipt as
            // one transaction; a newly selected B cannot receive a late A READY/PASSED receipt.
            com.unoone.agent.task.ModelTransitions.run {
                orchestrator.checkBrainSelection(selection)
                if (beforeStart != null && !beforeStart()) {
                    return@run Result.Error("Automatic start paused. Check Model status before retrying.")
                }
                var loaded = false
                try {
                    loadAndRecordOwned(orchestrator, modelManager, spec, path, lane, smoke,
                        recordSmokeFailure, selection) { loaded = true }
                } catch (failure: Throwable) {
                    if (loaded) try { orchestrator.unloadLlmModel() }
                    catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
                    throw failure
                }
            }
        }

        private const val ORDINARY_TRANSACTION_TIMEOUT_MS = 120_000L
        private suspend fun loadAndRecordOwned(
            orchestrator: AgentOrchestrator, modelManager: ModelManager, spec: BrainModelSpec,
            path: String, lane: String, smoke: Boolean, recordSmokeFailure: Boolean,
            selection: com.unoone.agent.core.task.ModelSelectionState.Snapshot<BrainModelSpec>,
            onLoaded: () -> Unit
        ): Result<Unit> {
            // R1 resource-intelligence instrumentation (UnoOne Power parity): bracket the real
            // native load with before→after available-RAM readings, recorded in the receipt so the
            // phone itself produces its memory evidence instead of inheriting desktop numbers.
            val ramBefore = modelManager.availableRamNow()
            val port = NativeBrainPort(orchestrator, spec, transactionOwnsDeadline = true, ordinarySelection = selection)
            val t0 = System.currentTimeMillis()
            val load = port.load(path)
            if (load is StagedActivation.LoadOutcome.Loaded) onLoaded()
            val loadMs = System.currentTimeMillis() - t0
            orchestrator.checkBrainSelection(selection)
            if (load is StagedActivation.LoadOutcome.Failed) {
                modelManager.recordNativeLoad(spec.manifestId, NativeLoadReceipt.Outcome.FAILED, lane,
                    reason = (if (load.outOfMemory) "OOM:" else "BAD_LOAD:") + load.message, loadMs = loadMs,
                    availableRamBytesAfter = modelManager.availableRamNow(), availableRamBytesBefore = ramBefore)
                return Result.Error(load.message)
            }
            val backend = (load as StagedActivation.LoadOutcome.Loaded).backend
            check(port.isCandidateCurrent(path) && orchestrator.loadedBrainBackend() == backend) {
                "Ordinary load has no exact usable resident identity"
            }
            if (!smoke) return Result.Success(Unit)
            val s0 = System.currentTimeMillis()
            val outcome = port.smoke()
            val smokeMs = System.currentTimeMillis() - s0
            val ramAfter = modelManager.availableRamNow()
            orchestrator.checkBrainSelection(selection)
            check(port.isCandidateCurrent(path) && orchestrator.loadedBrainBackend() == backend) {
                "Ordinary smoke lost exact resident identity; no receipt recorded"
            }
            when (outcome) {
                is StagedActivation.SmokeOutcome.Passed -> modelManager.recordNativeLoad(spec.manifestId,
                    NativeLoadReceipt.Outcome.PASSED, lane, backend = backend, loadMs = loadMs, smokeMs = smokeMs, smokeTokens = outcome.tokens, smokeProbes = outcome.probes,
                    availableRamBytesAfter = ramAfter, availableRamBytesBefore = ramBefore)
                is StagedActivation.SmokeOutcome.Failed -> {
                    Logger.w("NativeBrainPort: ${spec.displayName} loaded but smoke failed ($lane): ${outcome.message}")
                    if (recordSmokeFailure) modelManager.recordNativeLoad(spec.manifestId, NativeLoadReceipt.Outcome.FAILED, lane,
                        reason = "BAD_SMOKE:${outcome.message}", backend = backend, loadMs = loadMs, smokeMs = smokeMs,
                        availableRamBytesAfter = ramAfter, availableRamBytesBefore = ramBefore)
                }
            }
            if (ramBefore != null && ramAfter != null) {
                Logger.i("NativeBrainPort: RAM instrumentation ($lane, ${spec.displayName}): before ${ramBefore / (1024 * 1024)} MB, after load+smoke ${ramAfter / (1024 * 1024)} MB")
            }
            return Result.Success(Unit)
        }
    }
}
