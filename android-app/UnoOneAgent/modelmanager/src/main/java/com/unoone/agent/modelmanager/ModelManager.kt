package com.unoone.agent.modelmanager

import android.content.Context
import com.unoone.agent.core.model.BrainModelRegistry
import com.unoone.agent.core.model.BrainModelSpec
import com.unoone.agent.core.modeladmission.LoadAdmission
import com.unoone.agent.core.modeladmission.NativeLoadReceipt
import com.unoone.agent.core.util.Logger
import com.unoone.agent.storage.dao.ModelMetadataDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.unoone.agent.core.model.ModelArtifactLeases
import com.unoone.agent.core.model.VerifiedModelAsset
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json

/**
 * Source-of-truth model filesystem facade.
 *
 * UnoOne stores models below the app-private models root using typed subdirectories. The bundled
 * manifest is the only install catalogue. If it cannot be parsed, model detection and installation
 * fail closed instead of inventing fallback descriptors or directories.
 */
class ModelManager(
    private val context: Context,
    private val modelMetadataDao: ModelMetadataDao? = null
) {

    private val manifestLoader = ModelManifestLoader()
    private val artifactVerifier = ArtifactVerifier(PreferencesVerificationRecordStore(context))
    private val installer: ModelInstaller by lazy {
        ModelInstaller(appPrivateModelPath, modelMetadataDao) { name ->
            runCatching { context.assets.open(name) }.getOrNull()
        }
    }

    private val appPrivateModelPath: String
        get() = context.getExternalFilesDir("models")?.absolutePath
            ?: context.filesDir.resolve("models").absolutePath

    private val bundles get() = ModelBundleStore(File(appPrivateModelPath))
    private val admission by lazy { AndroidModelAdmission(context, File(appPrivateModelPath)) }

    /** v1 pointer reader with read-only legacy-layout fallback; never rewrites standalone .bin files.
     * A pointer that exists but whose bundle fails verification resolves to a non-existent folder:
     * health reports missing and the legacy flat layout is NOT silently substituted.
     */
    private fun resolvedFolder(descriptor: ModelDescriptor): File {
        // Speech routing and language preference are published in ONE durable preference edit.
        // A corrupt routed bundle must never fall back to a legacy directory.
        if (descriptor.type in SPEECH_TYPES) {
            val route = speechPreferences.getString(speechRouteKey(descriptor.id), null)
            if (route != null) return runCatching { speechBundle(descriptor, route).root }.getOrElse {
                File(appPrivateModelPath, ".speech-integrity-failed/${descriptor.id}")
            }
        }
        val store = bundles
        if (!store.hasPointer(descriptor.id)) return File(appPrivateModelPath, descriptor.folder)
        return runCatching { store.active(descriptor.id)?.root }.getOrNull()
            ?: File(appPrivateModelPath, ".bundles-v1/${descriptor.id}/.integrity-failed").also {
                Logger.w("ModelManager: active bundle for ${descriptor.id} failed integrity; reporting missing")
            }
    }
    private val speechPreferences get() = context.getSharedPreferences("unoone_settings", Context.MODE_PRIVATE)
    private fun speechRouteKey(id: String) = "speech_active_v1_$id"
    private fun speechBundle(descriptor: ModelDescriptor, route: String): ModelBundleStore.Staged {
        val parts = route.split('|')
        require(parts.size == 2 && parts[0].matches(Regex("bundle-[a-f0-9-]{36}")))
        require(parts[1].matches(Regex("[a-f0-9]{64}"))) { "Invalid speech identity" }
        return ModelBundleStore.Staged(descriptor.id, parts[1], parts[0],
            File(appPrivateModelPath, ".bundles-v1/${descriptor.id}/${parts[0]}")).also {
            checkCommittedSpeechBundle(descriptor, it)
        }
    }

    private fun checkCommittedSpeechBundle(descriptor: ModelDescriptor, stage: ModelBundleStore.Staged) {
        check(bundles.verify(stage)) { "Speech bundle integrity failed" }
        val raw = File(stage.root, ".bundle-descriptor-v1.json").readText()
        check(ModelBundleStore.sha256(raw.toByteArray()) == stage.identity) { "Speech descriptor identity mismatch" }
        val previous = kotlinx.serialization.json.Json.decodeFromString(ModelDescriptor.serializer(), raw)
        check(SpeechProfileCompatibility.samePayload(previous, descriptor)) { "Speech payload catalogue changed" }
    }

    class SpeechCandidate internal constructor(val descriptor: ModelDescriptor, val root: File,
        internal val staged: ModelBundleStore.Staged?)

    /** Explicit activation may select a sealed stage. Startup only reads committed routes/legacy. */
    fun speechCandidate(id: String, activateStaged: Boolean = false): SpeechCandidate {
        val descriptor = requireNotNull(findModel(id))
        require(descriptor.type in SPEECH_TYPES)
        val stage = if (activateStaged) stagedBundle(id) else null
        val root = stage?.root ?: resolvedFolder(descriptor)
        check(verifySpeechRoot(descriptor, root)) { "Speech dependency missing or unverified: $id" }
        return SpeechCandidate(descriptor, root, stage)
    }

    /** Exact descriptor binding for native initializers, including sealed candidates before commit.
     * Caller cannot authorize an arbitrary copied directory merely by giving it a familiar name.
     */
    fun speechDescriptorAt(root: File, type: ModelType, expectedId: String? = null): ModelDescriptor? =
        loadManifest().models.filter { it.type == type && (expectedId == null || it.id == expectedId) }
            .singleOrNull { verifySpeechRoot(it, root) }

    fun verifySpeechRoot(descriptor: ModelDescriptor, root: File): Boolean = runCatching {
        require(descriptor.type in SPEECH_TYPES)
        val legacy = File(appPrivateModelPath, descriptor.folder).canonicalFile
        if (root.canonicalFile != legacy) {
            val route = speechPreferences.getString(speechRouteKey(descriptor.id), null)
            val committed = if (route != null) speechBundle(descriptor, route) else bundles.active(descriptor.id)
            if (committed?.root?.canonicalFile == root.canonicalFile) checkCommittedSpeechBundle(descriptor, committed)
            else {
                val stage = ModelBundleStore.Staged(descriptor.id, admission.identity(descriptor), root.name, root)
                check(bundles.verify(stage))
            }
        } else {
            // Existing legacy installation is read-only; once routed, do not silently fall back.
            require(speechPreferences.getString(speechRouteKey(descriptor.id), null) == null)
            require(!bundles.hasPointer(descriptor.id))
        }
        require(descriptor.files.isNotEmpty())
        descriptor.files.forEach { entry ->
            if (entry.archive) check(installer.archiveAlreadyExtracted(entry, root))
            else {
                val file = File(root, entry.name)
                require(isSafeChild(root, file) && file.isFile && entry.sizeBytes > 0 && file.length() == entry.sizeBytes)
                require(entry.sha256.matches(Regex("[a-fA-F0-9]{64}")))
                check(computeSha256(file.absolutePath).equals(entry.sha256, true))
            }
        }
        true
    }.getOrDefault(false)

    /** Only the speech lifecycle owner calls this, AFTER native initialization AND smoke of every
     * candidate. No bundle is deleted, copied to legacy, or independently promoted.
     * One atomic SharedPreferences file publication binds language and all dependency routes.
     */
    class SpeechSelectionIndeterminate : IllegalStateException("Speech preference rollback failed; state uncertain, restart/repair required")

    fun commitSpeechSelection(language: String, candidates: List<SpeechCandidate>, checkOwner: () -> Unit): Boolean {
        candidates.forEach { check(verifySpeechRoot(it.descriptor, it.root)) }
        checkOwner()
        val keys = candidates.map { speechRouteKey(it.descriptor.id) } + "voice_language"
        val before = keys.associateWith { speechPreferences.getString(it, null) }
        val editor = speechPreferences.edit().putString("voice_language", language)
        candidates.forEach { c -> c.staged?.let { editor.putString(speechRouteKey(c.descriptor.id), "${it.bundleId}|${it.identity}") } }
        checkOwner()
        if (runCatching { editor.commit() }.getOrDefault(false)) {
            speechRevision.incrementAndGet()
            return true
        }
        // commit(false) may have changed the in-memory preference map; restore under SAME owner.
        val restore = speechPreferences.edit()
        before.forEach { (key, value) -> if (value == null) restore.remove(key) else restore.putString(key, value) }
        if (!runCatching { restore.commit() }.getOrDefault(false)) throw SpeechSelectionIndeterminate()
        return false
    }

    fun resolvedSpeechFolder(id: String): File? = findModel(id)?.takeIf { it.type in SPEECH_TYPES }?.let {
        resolvedFolder(it).takeIf { root -> verifySpeechRoot(it, root) }
    }

    fun deviceCheck(id: String, loading: Boolean = false): AndroidModelAdmission.Check =
        admission.check(requireNotNull(findModel(id)) { "Unknown model id" }, loading)
    fun approveManualInstall(id: String, allowMetered: Boolean): Boolean =
        admission.approveManual(requireNotNull(findModel(id)), allowMetered)
    data class SpeechReview(val identity: String, val summary: String)
    fun speechReview(ids: List<String>): SpeechReview {
        val descriptors = ids.distinct().map { requireNotNull(findModel(it)) }
        require(descriptors.all { it.type in SPEECH_TYPES && it.speechResourceReview != null })
        val profiles = descriptors.map(admission::profile)
        val download = profiles.fold(0L) { n, p -> Math.addExact(n, p.downloadBytes) }
        val installed = profiles.fold(0L) { n, p -> Math.addExact(n, requireNotNull(p.installedBytes)) }
        val ram = profiles.fold(0L) { n, p -> Math.addExact(n, requireNotNull(p.workingSetEstimate)) }
        return SpeechReview(admission.speechReviewIdentity(descriptors),
            "Dependencies: ${ids.joinToString()}.\n$download pinned transfer/asset bytes. " +
            "$installed bytes maximum expanded payload (enforced archive caps, NOT measured size).\n" +
            "${admission.speechDiskReservation(descriptors)} bytes staging disk budget including headroom; old files retained.\n" +
            "$ram bytes candidate RAM ESTIMATE, plus ALL resident speech engines; NOT measured RSS or a performance guarantee.\n" +
            "Consent lasts 24 hours for these exact descriptor identities. Live low-memory, disabled, compatibility and aggregate budgets remain hard refusals. Native smoke can fail; staged is not active.")
    }
    fun approveSpeech(ids: List<String>, reviewIdentity: String, allowMetered: Boolean): Boolean =
        admission.approveSpeech(ids.distinct().map { requireNotNull(findModel(it)) }, reviewIdentity, allowMetered)
    fun beforeSpeechLoad(ids: List<String>, requireConsent: Boolean, residentEstimate: Long,
        candidateEstimate: Long, remainingEstimate: Long): String? = admission.beforeSpeechLoad(
        ids.distinct().map { requireNotNull(findModel(it)) }, requireConsent, residentEstimate, candidateEstimate, remainingEstimate)

    fun revokeManualInstall(id: String) { admission.revoke(requireNotNull(findModel(id))) }
    /** True when the model resolves from the pre-receipt legacy flat layout (no v1 pointer). */
    fun isLegacyInstalled(id: String): Boolean {
        val descriptor = findModel(id) ?: return false
        if (descriptor.type in SPEECH_TYPES && speechPreferences.contains(speechRouteKey(descriptor.id))) return false
        if (bundles.hasPointer(descriptor.id)) return false
        val folder = File(appPrivateModelPath, descriptor.folder)
        return folder.isDirectory && folder.walkTopDown().any { it.isFile && !it.name.endsWith(".part") && it.length() > 0L }
    }
    /** Single decision function for explicit load, boot auto-load and staged activation. */
    fun loadDecision(id: String, purpose: LoadAdmission.Purpose = LoadAdmission.Purpose.EXPLICIT_LOAD): LoadAdmission.Decision =
        admission.decide(requireNotNull(findModel(id)) { "Unknown model id" }, purpose, isLegacyInstalled(id))
    fun beforeNativeLoad(id: String, purpose: LoadAdmission.Purpose = LoadAdmission.Purpose.EXPLICIT_LOAD): String? = runCatching {
        loadDecision(id, purpose).let { if (it.allowed) null else it.reason }
    }.getOrElse { "Native Device Check unavailable; paused" }
    /** Three honest states for the UI: QUALIFIED / WORKS_HERE / UNKNOWN. Unknown is not refused. */
    fun evidenceState(id: String): LoadAdmission.EvidenceState = runCatching {
        val d = requireNotNull(findModel(id)); LoadAdmission.evidenceState(admission.evidence(d, isLegacyInstalled(id)))
    }.getOrDefault(LoadAdmission.EvidenceState.UNKNOWN)
    fun latestReceipt(id: String): NativeLoadReceipt? = runCatching {
        val d = requireNotNull(findModel(id)); admission.evidence(d, false).latestReceipt
    }.getOrNull()
    /** R1 instrumentation: light available-RAM reading (see [AndroidModelAdmission.availableRamNow]). */
    fun availableRamNow(): Long? = runCatching { admission.availableRamNow() }.getOrNull()
    /** Only native adapters call this, after a real load (+ smoke). Never from UI/sync/worker data. */
    fun recordNativeLoad(id: String, outcome: NativeLoadReceipt.Outcome, lane: String, reason: String = "",
        backend: String = "", loadMs: Long = 0, smokeMs: Long = 0, smokeTokens: Int = 0,
        availableRamBytesAfter: Long? = null, availableRamBytesBefore: Long? = null, smokeProbes: Int = 0): NativeLoadReceipt? = runCatching {
        val d = requireNotNull(findModel(id))
        admission.record(d, outcome, lane, reason, backend, loadMs, smokeMs, smokeTokens, null,
            availableRamBytesAfter, availableRamBytesBefore, smokeProbes)
    }.onFailure { Logger.w("ModelManager: receipt not recorded for $id: ${it.message}") }.getOrNull()
    fun stagedBundle(id: String): ModelBundleStore.Staged? = findModel(id)?.let {
        bundles.latestStaged(id, admission.identity(it))
    }
    /** A sealed bundle exists but nothing is routed: activation is pending, the legacy folder is empty. */
    fun stagedNotActive(id: String): Boolean = findModel(id)?.let {
        stagedBundle(id)?.let { stage -> if (it.type in SPEECH_TYPES) stage.root.canonicalFile != resolvedFolder(it).canonicalFile else stage.bundleId != bundles.active(it.id)?.bundleId } == true
    } == true
    /** Returns the exact runtime load path inside a candidate bundle root, or null when absent. */
    fun loadPathWithin(root: File, spec: BrainModelSpec): String? = when (spec.runtime) {
        com.unoone.agent.core.model.BrainRuntime.LITERT_LM -> File(root, spec.fileName).takeIf { it.isFile }?.absolutePath
        com.unoone.agent.core.model.BrainRuntime.LLAMA_CPP -> root.takeIf { it.isDirectory }?.absolutePath
    }
    /** Promotion requires current consent, fresh hard admission and single-resident checked rollback. */
    suspend fun activateStaged(bundle: ModelBundleStore.Staged, loader: ModelBundleStore.NativeLoader): Boolean {
        val descriptor = requireNotNull(findModel(bundle.modelId))
        check(bundle.identity == admission.identity(descriptor)) { "Staged profile no longer matches catalogue" }
        val modelId = bundle.modelId
        val identity = bundle.identity
        fun denial(postLoad: Boolean): String? =
            runCatching {
                admission.decide(descriptor, LoadAdmission.Purpose.ACTIVATION, isLegacyInstalled(modelId),
                    justMeasuredNativePass = postLoad).let { if (it.allowed) null else it.reason }
            }.getOrElse { "Device Check unavailable; paused" }
        return bundles.activate(bundle, object : ModelBundleStore.NativeLoader by loader {
            override fun freshAdmissionError(): String? {
                val error = denial(postLoad = false) ?: loader.freshAdmissionError()
                if (error != null) recordActivationDenial(modelId, identity, "PRE", error)
                return error
            }
            override fun freshPostLoadAdmissionError(): String? {
                val error = denial(postLoad = true) ?: loader.freshPostLoadAdmissionError()
                if (error != null) recordActivationDenial(modelId, identity, "POST", error)
                return error
            }
        })
    }

    /** Device-local diagnostic trail for activation denials (additive; nothing reads it for admission).
     * Lives next to the native-load receipts so on-device forensics never depend on logcat. */
    private fun recordActivationDenial(modelId: String, identity: String, phase: String, reason: String) {
        runCatching {
            val dir = File(File(appPrivateModelPath, ".receipts-v1"), modelId)
            check(dir.isDirectory || dir.mkdirs())
            val line = "${System.currentTimeMillis()}\t$phase\t${reason.replace('\n', ' ').replace('\t', ' ')}\n"
            File(dir, "$identity.denials.tsv").appendText(line)
        }.onFailure { Logger.w("ModelManager: activation denial not recorded for $modelId: ${it.message}") }
    }
    fun cleanupPartial(id: String) { findModel(id)?.let { bundles.cleanupPartial(id, admission.identity(it)) } }

    fun loadManifest(): ModelManifest = manifestLoader.load(context)

    fun findModel(id: String): ModelDescriptor? = manifestLoader.find(context, id)

    /** Verifies every declared file against its exact size and SHA-256. */
    suspend fun modelHealth(id: String, forceVerify: Boolean = false): HealthResult = withContext(Dispatchers.IO) {
        val descriptor = findModel(id)
            ?: return@withContext HealthResult(
                modelId = id,
                healthy = false,
                verified = false,
                missing = emptyList(),
                sizeMismatch = emptyList(),
                checksumMismatch = emptyList(),
                unverified = emptyList(),
                message = "Unknown model id"
            )

        val folder = resolvedFolder(descriptor)
        val missing = mutableListOf<String>()
        val sizeMismatch = mutableListOf<String>()
        val checksumMismatch = mutableListOf<String>()
        val unverified = mutableListOf<String>()

        for (file in descriptor.files) {
            if (file.archive) {
                val extractedName = file.extractsTo?.takeIf { it.isNotBlank() }
                    ?: file.name.substringBeforeLast('.')
                val extracted = File(folder, extractedName)
                if (!extracted.exists() || !extracted.isDirectory || extracted.listFiles().isNullOrEmpty()) {
                    missing += file.name
                } else if (!installer.archiveAlreadyExtracted(file, folder)) {
                    checksumMismatch += file.name
                }
                continue
            }

            val target = File(folder, file.name)
            if (!target.exists() || target.length() == 0L) {
                missing += file.name
                continue
            }
            if (file.sizeBytes == 0L || file.sha256.isBlank()) {
                unverified += file.name
                continue
            }
            if (target.length() != file.sizeBytes) {
                sizeMismatch += file.name
                continue
            }
            val verification = artifactVerifier.verify(
                descriptor,
                file,
                target,
                loadManifest().manifestVersion,
                force = forceVerify
            )
            if (!verification.verified) checksumMismatch += file.name
        }

        val healthy = missing.isEmpty() && sizeMismatch.isEmpty() && checksumMismatch.isEmpty()
        val verified = healthy && unverified.isEmpty()
        val message = when {
            !healthy -> "Needs repair (missing/size/hash mismatch)"
            unverified.isNotEmpty() -> "Present — integrity metadata incomplete; release blocked"
            else -> "Verified"
        }
        HealthResult(
            modelId = id,
            healthy = healthy,
            verified = verified,
            missing = missing,
            sizeMismatch = sizeMismatch,
            checksumMismatch = checksumMismatch,
            unverified = unverified,
            message = message
        )
    }

    suspend fun installModel(
        id: String,
        shouldCancel: () -> Boolean = { false },
        onProgress: ((
            modelId: String,
            fileIndex: Int,
            totalFiles: Int,
            file: String,
            downloaded: Long,
            total: Long
        ) -> Unit)? = null
    ): ModelInstaller.InstallResult {
        val descriptor = findModel(id)
            ?: return ModelInstaller.InstallResult.Failure("Unknown model id: $id")
        // Manager is a second boundary: direct callers cannot bypass the worker's Device Check.
        // DOWNLOAD purpose: staging must not be cancelled by a transient memory-estimate dip;
        // the activation lane still full-enforces the load admission with real receipts.
        val gate = runCatching { admission.downloadGuard(descriptor) }
            .getOrElse { return ModelInstaller.InstallResult.Failure("Device Check unavailable; paused") }
        gate()?.let { return ModelInstaller.InstallResult.Failure(it) }
        val result = installer.install(
            descriptor,
            onProgress?.let { callback ->
                ModelInstaller.ProgressListener { mid, fileIndex, totalFiles, file, downloaded, total ->
                    callback(mid, fileIndex, totalFiles, file, downloaded, total)
                }
            },
            shouldCancel = shouldCancel,
            admission = gate
        )
        if (descriptor.type in SPEECH_TYPES) speechRevision.incrementAndGet()
        // Staged is deliberately NOT active and must not seed the live verification cache.
        return result
    }

    /** Deletes only a manifest-resolved folder beneath the app-private models root. */
    suspend fun uninstallModel(id: String) = withContext(Dispatchers.IO) {
        val descriptor = findModel(id)
            ?: run {
                Logger.w("ModelManager: refusing uninstall for unknown model '$id'")
                return@withContext
            }
        // Speech files can be shared by another language or a still-draining native engine.
        // Direct model uninstall has no speech lifecycle proof; fail closed rather than delete live bytes.
        check(descriptor.type !in SPEECH_TYPES) { "Speech uninstall requires a lifecycle-safe pack removal; retained" }
        val base = File(appPrivateModelPath)
        val folder = File(base, descriptor.folder)
        if (!isSafeChild(base, folder)) {
            Logger.w("ModelManager: refusing to uninstall '$id' outside models root (${folder.canonicalPath})")
            return@withContext
        }
        val writer = ModelArtifactLeases.write(id)
        try {
        requireManagedPath(folder)
        deleteDirectoryContents(folder)
        // Explicit user uninstall also removes every versioned bundle of this id (pointer first).
        bundles.uninstallAll(id, writer)
        runCatching { admission.revoke(descriptor) }
        artifactVerifier.invalidate(id)
        speechRevision.incrementAndGet()
        modelMetadataDao?.deleteByName(id)
        Logger.i("ModelManager: uninstalled $id")
        } finally { writer.close() }
    }

    suspend fun detectModels(): List<ModelStatus> = withContext(Dispatchers.IO) {
        val base = File(appPrivateModelPath)
        if (!base.exists()) base.mkdirs()

        val manifest = loadManifest()
        manifest.models.map { descriptor ->
            val folder = resolvedFolder(descriptor)
            val hasRealFile = folder.walkTopDown().any { file ->
                file.isFile && !file.name.endsWith(".part") && file.length() > 0L
            }
            val present = folder.exists() && folder.isDirectory && hasRealFile
            val sizeMb = if (present) {
                folder.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)
            } else 0L
            val health = if (present) modelHealth(descriptor.id) else null
            ModelStatus(
                name = descriptor.folder,
                type = descriptor.type.name,
                present = present,
                loaded = false,
                sizeMb = sizeMb,
                version = descriptor.version,
                expectedSha256 = descriptor.files.firstOrNull()?.sha256.orEmpty(),
                healthy = health?.healthy ?: false,
                verified = health?.verified ?: false
            )
        }.also { models ->
            Logger.d("Detected ${models.count { it.present }} models present out of ${models.size}")
        }
    }

    suspend fun verifyChecksum(path: String, expected: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(path)
        expected.matches(Regex("^[a-fA-F0-9]{64}$")) &&
            file.exists() &&
            computeSha256(path) == expected.lowercase()
    }

    private fun computeSha256(path: String): String? {
        return try {
            val file = File(path)
            if (!file.exists()) {
                null
            } else {
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        } catch (e: Exception) {
            Logger.e("Checksum computation failed for $path", e)
            null
        }
    }

    fun getStorageUsageMb(): Long {
        val base = File(appPrivateModelPath)
        if (!base.exists()) return 0L
        return base.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024 * 1024)
    }

    /** Creates only declared model folders plus non-model runtime directories. */
    fun ensureModelDirectories() {
        val base = File(appPrivateModelPath)
        val manifestFolders = loadManifest().models.map { it.folder }
        (manifestFolders + RUNTIME_DIRECTORIES).distinct().forEach { File(base, it).mkdirs() }
    }

    /**
     * Materializes the optional wake/VAD folder from the verified English ASR files when the
     * manifest declares both models as the exact same artifacts. This avoids a redundant network
     * download while still leaving the dedicated model folder independently verifiable.
     */
    suspend fun repairKwsFromVerifiedEnglishAsr(): Boolean =
        // Legacy folders are read-only. VoiceService resolves the verified English ASR fallback.
        modelHealth("sherpa-kws-en").verified

    suspend fun getLlmModelPath(): String? = getLlmModelPath(BrainModelRegistry.defaultProfile)

    /**
     * Returns only the exact, manifest-declared, integrity-verified model file.
     *
     * There is deliberately no "largest .litertlm" fallback: a stale E2B file, web artifact,
     * incomplete copy or manually dropped model must never be selected as UnoOne's brain.
     */
    suspend fun getLlmModelPath(spec: BrainModelSpec, forceVerify: Boolean = false): String? {
        if (spec.runtime != com.unoone.agent.core.model.BrainRuntime.LITERT_LM) return null
        val descriptor = findModel(spec.manifestId) ?: return null
        val artifact = descriptor.files.singleOrNull { file ->
            !file.archive && file.name.equals(spec.fileName, ignoreCase = false)
        } ?: return null
        if (descriptor.folder != spec.modelFolder || artifact.sha256.isBlank() || artifact.sizeBytes <= 0L) {
            return null
        }

        val folder = resolvedFolder(descriptor)
        val exact = File(folder, spec.fileName)
        if (!exact.isFile || exact.name.endsWith(".part") || exact.length() != artifact.sizeBytes) return null
        val verified = artifactVerifier.verify(
            descriptor,
            artifact,
            exact,
            loadManifest().manifestVersion,
            force = forceVerify
        )
        if (!verified.verified) return null
        return exact.absolutePath
    }

    /** Acquire BEFORE verification. Ownership crosses dispatchers explicitly; callers must close
     * their reference in finally, while native owners retain until close ACK. No cache hit can
     * substitute for this full verification at allocation, including exact snapshot restoration. */
    suspend fun acquireVerifiedModelAsset(path: String, spec: BrainModelSpec): VerifiedModelAsset {
        var completed: VerifiedModelAsset? = null
        try { return withContext(Dispatchers.IO) {
            val lease = ModelArtifactLeases.read(spec.manifestId)
            try {
                val descriptor = requireNotNull(findModel(spec.manifestId))
                require(descriptor.folder == spec.modelFolder)
                val loadFile = File(path)
                requireManagedPath(loadFile)
                val root = when (spec.runtime) {
                    com.unoone.agent.core.model.BrainRuntime.LLAMA_CPP -> loadFile
                    else -> requireNotNull(loadFile.parentFile)
                }
                val legacy = File(appPrivateModelPath, descriptor.folder)
                if (root.absoluteFile == legacy.absoluteFile) {
                    // Exact old snapshot remains valid even after a new pointer is committed.
                    // It is not discovery/fallback: the caller carries explicit restore authority.
                    require(root.isDirectory)
                } else {
                    val stage = ModelBundleStore.Staged(descriptor.id, admission.identity(descriptor), root.name, root)
                    check(bundles.verify(stage)) { "Unmanaged or unsealed model path" }
                }
                val expected = requireNotNull(loadPathWithin(root, spec))
                require(loadFile.absolutePath == expected) { "Unexpected runtime path" }
                require(descriptor.files.isNotEmpty())
                for (entry in descriptor.files) {
                    val file = File(root, entry.name)
                    requireManagedPath(file)
                    if (entry.archive) {
                        check(installer.archiveAlreadyExtracted(entry, root)) { "Unverified SDK inventory" }
                    } else {
                        require(entry.sizeBytes > 0 && entry.sha256.matches(Regex("[a-fA-F0-9]{64}")))
                        check(artifactVerifier.verify(descriptor, entry, file, loadManifest().manifestVersion, force = true).verified)
                    }
                }
                // SDK sidecars must not escape the locked inventory through symlinks.
                root.walkTopDown().onEnter { requireManagedPath(it); true }.forEach { requireManagedPath(it) }
                VerifiedModelAsset(path, spec, null, lease::close).also { completed = it }
            } catch (failure: Throwable) {
                java.io.Closeable { lease.close() }.use { throw failure }
            }
        } } catch (failure: Throwable) {
            completed?.close() // cancellation between IO completion and caller resumption
            throw failure
        }
    }

    /** Reject unmanaged paths, traversal and EVERY symlink below the app-owned root, not just
     * the final filename. The platform's external-files root itself may have system aliases. */
    private fun requireManagedPath(file: File) {
        val base = File(appPrivateModelPath).absoluteFile
        require(!java.nio.file.Files.isSymbolicLink(base.toPath())) { "Symlink model root refused" }
        require(file.isAbsolute && file.toPath().normalize().toFile() == file.absoluteFile)
        require(file.absolutePath.startsWith(base.path + File.separator)) { "Unmanaged writable model path" }
        var part: File? = file.absoluteFile
        while (part != null && part != base) {
            require(!java.nio.file.Files.isSymbolicLink(part.toPath())) { "Symlink model path refused" }
            part = part.parentFile
        }
        require(part == base && file.canonicalPath.startsWith(base.canonicalPath + File.separator))
    }

    data class VerifiedGgufArtifacts(val root: String, val decoderPath: String, val projectorPath: String)

    /** Exact pinned pair only; no glob discovery, partial activation or single-file readiness. */
    suspend fun getGgufModelArtifacts(spec: BrainModelSpec, forceVerify: Boolean = false): VerifiedGgufArtifacts? {
        if (spec != BrainModelRegistry.GUI_OWL_1_5_4B_INSTRUCT) return null
        val identity = com.unoone.agent.core.model.GuiOwlArtifact
        val descriptor = findModel(spec.manifestId) ?: return null
        if (descriptor.folder != identity.FOLDER || descriptor.files.size != 2) return null
        val expected = listOf(
            Triple(identity.DECODER, identity.DECODER_BYTES, identity.DECODER_SHA256),
            Triple(identity.PROJECTOR, identity.PROJECTOR_BYTES, identity.PROJECTOR_SHA256)
        )
        val root = resolvedFolder(descriptor)
        if (!isSafeChild(File(appPrivateModelPath), root)) return null
        for ((name, size, hash) in expected) {
            val entry = descriptor.files.singleOrNull { it.name == name } ?: return null
            if (entry.archive || entry.asset != null || entry.sizeBytes != size || entry.sha256 != hash ||
                entry.url != identity.url(name)) return null
            val file = File(root, name)
            if (!isSafeChild(root, file) || !file.isFile || file.length() != size) return null
        }
        if (!modelHealth(spec.manifestId, forceVerify = forceVerify).verified) return null
        return VerifiedGgufArtifacts(root.absolutePath, File(root, identity.DECODER).absolutePath,
            File(root, identity.PROJECTOR).absolutePath)
    }

    /** User/developer explicit verification always performs a complete SHA-256 pass. */
    suspend fun verifyLlmArtifact(spec: BrainModelSpec = BrainModelRegistry.defaultProfile): HealthResult {
        return modelHealth(spec.manifestId, forceVerify = true)
    }

    private fun isSafeChild(base: File, candidate: File): Boolean {
        val baseCanonical = base.canonicalFile
        val candidateCanonical = candidate.canonicalFile
        return candidateCanonical != baseCanonical &&
            candidateCanonical.path.startsWith(baseCanonical.path + File.separator)
    }

    private fun deleteDirectoryContents(folder: File) {
        if (!folder.exists()) return
        folder.walkTopDown().onEnter { requireManagedPath(it); true }.sortedByDescending { it.path }.forEach { file ->
            requireManagedPath(file)
            runCatching { file.delete() }
        }
        runCatching { folder.delete() }
    }

    data class ModelStatus(
        val name: String,
        val type: String,
        val present: Boolean,
        val loaded: Boolean,
        val sizeMb: Long,
        val version: String = "",
        val expectedSha256: String = "",
        val healthy: Boolean = false,
        val verified: Boolean = false
    )

    data class HealthResult(
        val modelId: String,
        val healthy: Boolean,
        val verified: Boolean = false,
        val missing: List<String>,
        val sizeMismatch: List<String>,
        val checksumMismatch: List<String>,
        val unverified: List<String> = emptyList(),
        val message: String
    )

    companion object {
        private val speechRevision = java.util.concurrent.atomic.AtomicLong()
        val speechInventoryRevision: Long get() = speechRevision.get()
        private val SPEECH_TYPES = setOf(ModelType.asr, ModelType.tts, ModelType.kws, ModelType.vad)
        private val RUNTIME_DIRECTORIES: List<String> = listOf(
            "staging"
        )
    }
}
