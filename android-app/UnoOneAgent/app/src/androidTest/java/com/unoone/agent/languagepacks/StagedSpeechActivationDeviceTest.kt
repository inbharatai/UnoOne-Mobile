package com.unoone.agent.languagepacks

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.unoone.agent.core.model.Result
import com.unoone.agent.modelmanager.ModelBundleStore
import com.unoone.agent.modelmanager.ModelDescriptor
import com.unoone.agent.modelmanager.ModelManager
import com.unoone.agent.voice.VoiceLanguage
import com.unoone.agent.voice.VoiceModule
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** DEVICE GATE, not executed by the host tests. No download and no invented native PASS.
 * Provision exact catalogue-pinned, already extracted dependencies beneath target app external
 * files /speech-fixtures/<model-id>/ (including espeak extraction receipt). Use a disposable
 * test app installation with no running microphone/service. Missing fixtures FAIL, not skip.
 */
@RunWith(AndroidJUnit4::class)
class StagedSpeechActivationDeviceTest {
    private class Isolated(base: Context) : ContextWrapper(base) {
        val namespace = "speech-device-${UUID.randomUUID()}"
        val root = File(base.filesDir, namespace).apply { mkdirs() }
        override fun getApplicationContext(): Context = this
        override fun startService(service: android.content.Intent): android.content.ComponentName? = null
        override fun getFilesDir() = root
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getExternalFilesDir(type: String?): File = File(root, type ?: "external").apply { mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("$namespace-$name", mode)
    }
    private fun stage(context: Isolated, id: String): File {
        val manager = ModelManager(context)
        val descriptor = requireNotNull(manager.findModel(id))
        val store = ModelBundleStore(context.getExternalFilesDir("models"))
        val json = Json.encodeToString(ModelDescriptor.serializer(), descriptor)
        val identity = ModelBundleStore.sha256(json.toByteArray())
        val partial = store.stageDirectory(id, identity)
        if (descriptor.type == com.unoone.agent.modelmanager.ModelType.asr) {
            for (resource in descriptor.files) {
                context.assets.open(requireNotNull(resource.asset)).use { source ->
                    partial.resolve(resource.name).outputStream().use { source.copyTo(it) }
                }
            }
        } else {
            val fixture = File(context.baseContext.getExternalFilesDir(null), "speech-fixtures/$id")
            assertTrue("Provision exact pinned fixture: $fixture", fixture.isDirectory)
            fixture.copyRecursively(partial, overwrite = false)
        }
        val sealed = store.seal(id, identity, json)
        assertTrue("Fixture must satisfy catalogue hashes", manager.verifySpeechRoot(descriptor, sealed.root))
        return sealed.root
    }
    @Test fun coldStageSmokeCommitAndFreshRuntimeResolveExactBundles() = runBlocking {
        val context = Isolated(ApplicationProvider.getApplicationContext())
        val manager = ModelManager(context)
        val voice = VoiceModule(context)
        val priorEnabled = com.unoone.agent.core.runtime.AgentRuntimeGate.isEnabled()
        try {
            val ids = listOf("tinyasr-hi", "sherpa-tts-hin")
            assertFalse(manager.modelHealth(ids.first()).healthy)
            val roots = ids.associateWith { stage(context, it) }
            assertTrue(ids.all { manager.stagedNotActive(it) })
            assertTrue(ids.none { manager.modelHealth(it).healthy })
            com.unoone.agent.core.runtime.AgentRuntimeGate.setEnabled(true)
            val review = manager.speechReview(listOf("tinyasr-hi", "sherpa-tts-hin"))
            assertTrue("Explicit reviewed aggregate consent", manager.approveSpeech(listOf("tinyasr-hi", "sherpa-tts-hin"), review.identity, false))
            val result = voice.reinitForLanguage("", "hi", activateStaged = true)
            assertTrue("Real JNI init/decode/synthesis required: $result", result.first is Result.Success && result.second is Result.Success)
            assertEquals("hi", voice.currentLanguage())
            ids.forEach { id ->
                assertEquals(roots[id]!!.canonicalFile, ModelManager(context).resolvedSpeechFolder(id)!!.canonicalFile)
                assertTrue(manager.modelHealth(id, forceVerify = true).verified)
                assertFalse(File(context.getExternalFilesDir("models"), manager.findModel(id)!!.folder).exists())
            }
            voice.releaseAsync().join()
            val restarted = VoiceModule(context)
            try {
                val restored = restarted.reinitForLanguage("") // must NOT need staging authority
                assertTrue(restored.first is Result.Success && restored.second is Result.Success)
                assertEquals("hi", restarted.currentLanguage())
            } finally { restarted.releaseAsync().join() }
        } finally { voice.releaseAsync().join(); com.unoone.agent.core.runtime.AgentRuntimeGate.setEnabled(priorEnabled); context.root.deleteRecursively() }
    }
    @Test fun missingDependencyCannotPromoteStageOrOverwriteLegacy() = runBlocking {
        val context = Isolated(ApplicationProvider.getApplicationContext())
        val manager = ModelManager(context)
        val legacy = File(context.getExternalFilesDir("models"), "speech/languages/en-IN/tts/keep.bin")
        legacy.parentFile!!.mkdirs(); legacy.writeBytes(byteArrayOf(1, 4, 9))
        val voice = VoiceModule(context)
        val priorEnabled = com.unoone.agent.core.runtime.AgentRuntimeGate.isEnabled()
        try {
            val staged = stage(context, "tinyasr-hi")
            com.unoone.agent.core.runtime.AgentRuntimeGate.setEnabled(true)
            val review = manager.speechReview(listOf("tinyasr-hi", "sherpa-tts-hin"))
            assertTrue("Explicit reviewed aggregate consent", manager.approveSpeech(listOf("tinyasr-hi", "sherpa-tts-hin"), review.identity, false))
            val result = voice.reinitForLanguage("", "hi", activateStaged = true)
            assertTrue(result.first is Result.Error || result.second is Result.Error)
            assertEquals(VoiceLanguage.DEFAULT, voice.currentLanguage())
            assertTrue(manager.stagedNotActive("tinyasr-hi"))
            assertTrue(staged.isDirectory)
            assertArrayEquals(byteArrayOf(1, 4, 9), legacy.readBytes())
            assertTrue(runCatching { manager.uninstallModel("tinyasr-hi") }.isFailure)
            assertTrue(staged.isDirectory)
        } finally { voice.releaseAsync().join(); com.unoone.agent.core.runtime.AgentRuntimeGate.setEnabled(priorEnabled); context.root.deleteRecursively() }
    }
}
