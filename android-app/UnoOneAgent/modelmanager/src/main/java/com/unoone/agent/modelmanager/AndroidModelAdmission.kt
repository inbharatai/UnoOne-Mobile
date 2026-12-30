package com.unoone.agent.modelmanager

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.StatFs
import com.unoone.agent.core.model.BrainModelRegistry
import com.unoone.agent.core.model.BrainRuntime
import com.unoone.agent.core.modeladmission.DeviceCondition
import com.unoone.agent.core.modeladmission.ManualAdmission
import com.unoone.agent.core.modeladmission.ManualAdmission.Observation
import com.unoone.agent.core.modeladmission.FileReceiptStore
import com.unoone.agent.core.modeladmission.LoadAdmission
import com.unoone.agent.core.modeladmission.LoadEvidence
import com.unoone.agent.core.modeladmission.NativeLoadReceipt
import com.unoone.agent.core.modeladmission.ReceiptStore
import com.unoone.agent.core.runtime.AgentRuntimeGate
import java.io.File
import java.util.zip.ZipFile

/** Native-only probe and device-local manual consent. WorkManager input is NEVER an approval. */
class AndroidModelAdmission(private val context: Context, private val modelRoot: File) {
    private val prefs get() = context.getSharedPreferences("model-manual-risk-v1", Context.MODE_PRIVATE)
    /** Descriptor identity (bundle store binding) and the Rust-core-aligned working-set profile. */
    fun identity(d: ModelDescriptor) = ModelMemoryProfile.identity(d)
    fun profile(d: ModelDescriptor): ManualAdmission.Profile = ModelMemoryProfile.profile(d)

    /** Device-local receipts: the only producer of "Works here" evidence. */
    val receipts: ReceiptStore by lazy { FileReceiptStore(modelRoot) }

    /** Local fingerprint hash (build fingerprint + total RAM + primary ABI). Never uploaded or displayed. */
    fun deviceFingerprint(): String {
        val total = runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            ActivityManager.MemoryInfo().also(manager::getMemoryInfo).totalMem
        }.getOrDefault(-1L)
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        return ModelBundleStore.sha256("${Build.FINGERPRINT}\n$total\n$abi".toByteArray())
    }

    fun evidence(d: ModelDescriptor, legacyInstalled: Boolean): LoadEvidence =
        receipts.evidence(d.id, identity(d), deviceFingerprint(), legacyInstalled)

    fun record(d: ModelDescriptor, outcome: NativeLoadReceipt.Outcome, lane: String, reason: String = "",
        backend: String = "", loadMs: Long = 0, smokeMs: Long = 0, smokeTokens: Int = 0,
        probe: ManualAdmission.Probe? = null,
        /** R1: RAM read right after the native load finished (see NativeLoadReceipt). */
        availableRamBytesAfter: Long? = null, availableRamBytesBefore: Long? = null, smokeProbes: Int = 0): NativeLoadReceipt {
        val receipt = NativeLoadReceipt(schemaVersion = 2, modelId = d.id, identity = identity(d), deviceFingerprint = deviceFingerprint(),
            outcome = outcome, reason = reason, backend = backend, loadMs = loadMs, smokeMs = smokeMs, smokeTokens = smokeTokens,
            totalRamBytes = probe?.totalRam?.measured(), availableRamBytesBefore = availableRamBytesBefore, smokeProbes = smokeProbes,
            availableRamBytesAfter = availableRamBytesAfter,
            recordedAtMs = System.currentTimeMillis(), lane = lane)
        receipts.record(receipt)
        return receipt
    }

    /**
     * R1 resource-intelligence instrumentation: one light memory reading (ActivityManager
     * MemoryInfo) without the heavy parts of [probe] — no APK ZIP scan, no /proc/cpuinfo parse.
     * Used by callers to bracket a native load with before→after available-RAM readings.
     */
    fun availableRamNow(): Long? = runCatching {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        info.availMem
    }.getOrNull()
    private fun <T> measure(block: () -> T): Observation<T> = try { Observation.detected(block()) }
        catch (_: Exception) { Observation.unknown() }
    fun probe(): ManualAdmission.Probe {
        val captured = System.currentTimeMillis()
        val memory = runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        }.getOrNull()
        fun memoryValue(read: (ActivityManager.MemoryInfo) -> Long): Observation<Long> =
            memory?.let { Observation.detected(read(it)) } ?: Observation.unknown()
        return ManualAdmission.Probe(captured,
            memoryValue { it.totalMem }, memoryValue { it.availMem }, memoryValue { it.threshold },
            memory?.let { Observation.detected(it.lowMemory) } ?: Observation.unknown(),
            measure { val r = Runtime.getRuntime(); r.maxMemory() - (r.totalMemory() - r.freeMemory()) },
            measure { check(modelRoot.isDirectory || modelRoot.mkdirs()); StatFs(modelRoot.absolutePath).availableBytes },
            Observation.detected(Build.VERSION.SDK_INT),
            measure { check(Build.SUPPORTED_ABIS.isNotEmpty()); Build.SUPPORTED_ABIS.first() },
            measure {
                val rows = File("/proc/cpuinfo").readLines().filter { it.substringBefore(':').trim().equals("Features", true) }
                check(rows.isNotEmpty())
                rows.map { it.substringAfter(':').trim().split(Regex("\\s+")).toSet() }.reduce { a, b -> a intersect b }
            },
            measure {
                val names = File(context.applicationInfo.nativeLibraryDir).listFiles()?.filter { it.isFile }?.map { it.name }?.toMutableSet() ?: mutableSetOf()
                // extractNativeLibs=false: inspect actual APK/split ZIP entries instead of claiming missing libraries.
                val abi = Build.SUPPORTED_ABIS.first()
                (listOf(context.applicationInfo.sourceDir) + context.applicationInfo.splitSourceDirs.orEmpty()).forEach { path ->
                    ZipFile(path).use { zip -> zip.entries().asSequence().filter { it.name.startsWith("lib/$abi/") && !it.isDirectory }
                        .forEach { names += it.name.substringAfterLast('/') } }
                }
                names.toSet()
            })
    }
    private fun policy(p: ManualAdmission.Profile): ManualAdmission.RiskPolicy? {
        val key = p.identity
        if (!prefs.getBoolean("$key.accepted", false)) return null
        return ManualAdmission.RiskPolicy(key, prefs.getInt("$key.context", -1),
            prefs.getLong("$key.issued", 0), prefs.getLong("$key.expires", 0),
            prefs.getLong("$key.download", 0), prefs.getLong("$key.store", 0),
            prefs.getBoolean("$key.metered", false), true)
    }
    /** Called ONLY by explicit native UI confirmation, not by worker or synced/renderer input. */
    fun approveManual(d: ModelDescriptor, allowMetered: Boolean): Boolean {
        val p = profile(d); val now = System.currentTimeMillis()
        val current = storeBytes(p) ?: return false
        val installed = p.installedBytes ?: return false
        val cap = try { Math.addExact(current, Math.addExact(Math.addExact(p.downloadBytes, installed), p.diskHeadroom)) }
            catch (_: ArithmeticException) { return false }
        return prefs.edit().putBoolean("${p.identity}.accepted", true)
            .putInt("${p.identity}.context", p.contextTokens).putLong("${p.identity}.issued", now)
            .putLong("${p.identity}.expires", now + 24 * 60 * 60 * 1000L)
            .putLong("${p.identity}.download", p.downloadBytes).putLong("${p.identity}.store", cap)
            .putBoolean("${p.identity}.metered", allowMetered).commit()
    }
    fun revoke(d: ModelDescriptor) { check(prefs.edit().putBoolean("${identity(d)}.accepted", false).commit()) }
    private fun storeBytes(profile: ManualAdmission.Profile): Long? = runCatching {
        // Reservation already covers this pending attempt. Never credit the old complete bundle.
        val pending = File(modelRoot, ".bundles-v1/${profile.modelId}/partial-${profile.identity}")
        modelRoot.walkTopDown().onEnter { it != pending }.filter { it.isFile }
            .fold(0L) { n, f -> Math.addExact(n, f.length()) }
    }.getOrNull()
    /** Explicit Offline Languages review, committed atomically for the exact dependency set.
     * A grant never overrides live memory/storage/compatibility checks. Not a load receipt. */
    fun approveSpeech(descriptors: List<ModelDescriptor>, expectedReview: String, allowMetered: Boolean): Boolean {
        if (speechReviewIdentity(descriptors) != expectedReview || descriptors.isEmpty()) return false
        val profiles = descriptors.map(::profile)
        if (descriptors.any { it.speechResourceReview == null } || profiles.any { it.installedBytes == null || it.workingSetEstimate == null }) return false
        val now = System.currentTimeMillis()
        val reserve = speechDiskReservation(descriptors)
        val available = probe().storage.measured() ?: return false
        if (available < reserve || !AgentRuntimeGate.isEnabled()) return false
        val current = storeBytes(profiles.first()) ?: return false
        val cap = Math.addExact(current, reserve)
        val edit = prefs.edit()
        for (p in profiles) {
            edit.putBoolean("${p.identity}.accepted", true).putInt("${p.identity}.context", p.contextTokens)
                .putLong("${p.identity}.issued", now).putLong("${p.identity}.expires", now + 24 * 60 * 60 * 1000L)
                .putLong("${p.identity}.download", p.downloadBytes).putLong("${p.identity}.store", cap)
                .putBoolean("${p.identity}.metered", allowMetered)
        }
        return edit.commit()
    }
    fun speechReviewIdentity(descriptors: List<ModelDescriptor>): String = ModelBundleStore.sha256(
        descriptors.sortedBy { it.id }.joinToString("\n") { identity(it) }.toByteArray())
    fun speechDiskReservation(descriptors: List<ModelDescriptor>): Long = descriptors.map(::profile).fold(
        com.unoone.agent.core.modeladmission.AdmissionOverheads.DISK_HEADROOM_BYTES) { n, p ->
        Math.addExact(n, Math.addExact(p.downloadBytes, requireNotNull(p.installedBytes)))
    }
    /** Current policy required for stages only. Already active/legacy speech remains usable with
     * hard live gates and the SAME aggregate budget; no receipt or broad manual override. */
    fun beforeSpeechLoad(descriptors: List<ModelDescriptor>, requireConsent: Boolean,
        residentEstimate: Long, candidateEstimate: Long, remainingEstimate: Long): String? {
        val now = System.currentTimeMillis()
        val observed = probe()
        for (d in descriptors) {
            val p = profile(d)
            if (d.speechResourceReview == null || p.workingSetEstimate == null || p.installedBytes == null) return "UNREVIEWED_SPEECH_PROFILE"
            SpeechResourceAdmission.check(p, observed, residentEstimate, candidateEstimate, remainingEstimate,
                AgentRuntimeGate.isEnabled(), condition().admissionBlocker())?.let { return it }
            if (requireConsent) {
                SpeechResourceAdmission.consent(p, policy(p), now)?.let { return it }
            }
        }
        return null
    }

    private var recentProbe: ManualAdmission.Probe? = null
    data class Check(val profile: ManualAdmission.Profile, val probe: ManualAdmission.Probe,
        val decision: ManualAdmission.Decision, val physicalPreview: ManualAdmission.Decision, val ordinaryStatus: String = "NOT_YET_QUALIFIED",
        val evidence: LoadAdmission.EvidenceState = LoadAdmission.EvidenceState.UNKNOWN,
        /** Additive resource-intelligence reading; mirrors the contract vocabulary in [summary]. */
        val condition: DeviceCondition = DeviceCondition(),
        /** Download-lane decisions (Purpose.DOWNLOAD): memory-estimate misses annotate instead of deny. */
        val decisionDownload: ManualAdmission.Decision = decision,
        val downloadPreview: ManualAdmission.Decision = physicalPreview) {
        fun evidenceLabel(): String = when (evidence) {
            LoadAdmission.EvidenceState.QUALIFIED -> "Qualified (signed physical-device record)"
            LoadAdmission.EvidenceState.WORKS_HERE -> "Works here (native load + smoke recorded on this device; unsigned)"
            LoadAdmission.EvidenceState.UNKNOWN -> "Unknown (no load evidence on this device; this is not a refusal)"
        }
        fun summary(): String = "Evidence: ${evidenceLabel()}.\nOrdinary recommendation: $ordinaryStatus — no signed qualification records.\n" +
            "${profile.downloadBytes} bytes download; installed reservation bytes (archive caps, not measured expansion) ${profile.installedBytes ?: "UNKNOWN"}; context ${profile.contextTokens}.\n" +
            "Available RAM ${probe.availableRam.value ?: "UNKNOWN"}; low-memory threshold ${probe.lowMemoryThreshold.value ?: "UNKNOWN"}; " +
            "manual working-set ESTIMATE ${profile.workingSetEstimate ?: "UNKNOWN"}; required headroom ${physicalPreview.requiredAvailable ?: "UNKNOWN"}.\n" +
            "Native process ceiling UNKNOWN; library presence is detected only, not load validation.\nHardware preflight: ${physicalPreview.reason}. Manual lane: ${decision.reason}. " +
            "Download only stages; explicit activation unloads the old runtime, verifies a native load + smoke, and checks restoration on failure. No device performance guarantee.\n" +
            "Device condition: thermal ${condition.mirroredThermal() ?: "UNKNOWN"}${condition.admissionBlocker()?.let { " (load refusal: $it)" } ?: ""}; battery ${condition.batteryPercent ?: "UNKNOWN"}%${if (condition.batteryPercent != null) (if (condition.charging == true) ", charging" else "") else ""}; battery-saver ${condition.powerSaveMode?.toString() ?: "UNKNOWN"}."
    }
    /** Live device condition for the resource-intelligence adapter (thermal/battery/power-save). */
    private val conditionObserver by lazy { DeviceConditionObserver(context) }
    fun condition(): DeviceCondition = runCatching { conditionObserver.observe() }.getOrElse { DeviceCondition() }

    /**
     * One guard per transfer. Keep the exact profile, refresh storage and hardware at most
     * once a second, and read consent, app state and network policy for every buffer.
     * Loading and activation use independent fresh checks. No receipt scans in this loop.
     */
    internal fun downloadGuard(d: ModelDescriptor): () -> String? {
        val p = profile(d)
        val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        var snapshot: ManualAdmission.Probe? = null
        var stored: Long? = null
        return {
            runCatching {
                val time = System.currentTimeMillis()
                val measured = snapshot?.takeIf { time >= it.capturedAtMs && time - it.capturedAtMs < 1000 }
                    ?: probe().also {
                        stored = storeBytes(p)
                        snapshot = it
                    }
                @Suppress("MissingPermission") val connected = network?.activeNetwork != null
                @Suppress("MissingPermission") val metered = network?.isActiveNetworkMetered
                val decision = ManualAdmission.assess(p, measured, policy(p), System.currentTimeMillis(),
                    AgentRuntimeGate.isEnabled(), connected, metered, stored, purpose = ManualAdmission.Purpose.DOWNLOAD)
                if (decision.allowed) null else decision.reason
            }.getOrElse { "Device Check unavailable; paused" }
        }
    }

    fun check(d: ModelDescriptor, loading: Boolean = false): Check {
        val p = profile(d)
        // Never change capturedAt to make old observations look fresh. Short reuse avoids APK scans
        // per network buffer; current local consent is still read on every call.
        val started = System.currentTimeMillis()
        val probe = recentProbe?.takeIf { !loading && started >= it.capturedAtMs && started - it.capturedAtMs < 1000 }
            ?: probe().also { recentProbe = it }
        val now = System.currentTimeMillis()
        val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        // The declaring app manifest holds ACCESS_NETWORK_STATE; both calls are additionally
        // runCatching-guarded (a revoked permission degrades to connected=false, never crashes).
        @Suppress("MissingPermission") val connected = runCatching { network?.activeNetwork != null }.getOrDefault(false)
        @Suppress("MissingPermission") val metered = runCatching { network?.isActiveNetworkMetered }.getOrNull()
        val current = storeBytes(p)
        val previewOnly = ManualAdmission.RiskPolicy(p.identity, p.contextTokens, now, now + 1000,
            p.downloadBytes, Long.MAX_VALUE, true, true)
        val preview = ManualAdmission.assess(p, probe, previewOnly, now, AgentRuntimeGate.isEnabled(),
            connected, metered, current, loading)
        val decisionManual = ManualAdmission.assess(p, probe, policy(p), now,
            AgentRuntimeGate.isEnabled(), connected, metered, current, loading)
        return Check(p, probe, decisionManual, preview,
            decisionDownload = ManualAdmission.assess(p, probe, policy(p), now,
                AgentRuntimeGate.isEnabled(), connected, metered, current, loading, ManualAdmission.Purpose.DOWNLOAD),
            downloadPreview = ManualAdmission.assess(p, probe, previewOnly, now,
                AgentRuntimeGate.isEnabled(), connected, metered, current, loading, ManualAdmission.Purpose.DOWNLOAD),
            evidence = LoadAdmission.evidenceState(evidence(d, legacyInstalled = false)),
            condition = condition())
    }

    /** One decision function for load/boot/activation; see [LoadAdmission]. */
    fun decide(d: ModelDescriptor, purpose: LoadAdmission.Purpose, legacyInstalled: Boolean = false,
        /** Pass true only AFTER a PASSED native load + smoke on this exact candidate. */
        justMeasuredNativePass: Boolean = false): LoadAdmission.Decision {
        val p = profile(d)
        val probe = probe().also { recentProbe = it }
        val now = System.currentTimeMillis()
        val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        // Declaring manifest holds ACCESS_NETWORK_STATE; runCatching degrades safely.
        @Suppress("MissingPermission") val connected = runCatching { network?.activeNetwork != null }.getOrDefault(false)
        @Suppress("MissingPermission") val metered = runCatching { network?.isActiveNetworkMetered }.getOrNull()
        // Resource-intelligence adapter: the live measured condition rides the decision; a hard
        // measured refusal (severe thermal, low battery in battery-saver) dominates evidence.
        return LoadAdmission.decide(p, probe, policy(p), evidence(d, legacyInstalled), purpose, now,
            AgentRuntimeGate.isEnabled(), connected, metered, storeBytes(p), condition(), justMeasuredNativePass)
    }
}
