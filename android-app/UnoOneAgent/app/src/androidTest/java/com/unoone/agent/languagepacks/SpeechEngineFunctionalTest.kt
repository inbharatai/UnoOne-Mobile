package com.unoone.agent.languagepacks

import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.unoone.agent.core.model.Result
import com.unoone.agent.modelmanager.ModelManager
import com.unoone.agent.voice.tts.SherpaTtsEngine
import com.unoone.agent.voice.stt.TinyAsrEngine
import com.unoone.agent.voice.VoiceLanguage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** Load each activated speech pair, synthesize a sample and verify TinyASR accepts silence. */
class SpeechEngineFunctionalTest {

    private val tag = "UnoOneSpeech"

    private data class Lang(val code: String, val folder: String, val sample: String)

    private val langs = listOf(
        Lang("en", "en-IN", "Hello, this is an offline speech test on the Xiaomi 14."),
        Lang("hi", "hi-IN", "नमस्ते, यह एक ऑफ़लाइन आवाज़ परीक्षण है।")
    )

    @Test
    fun ttsAllLanguagesAndSttEnginesInit() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val manager = ModelManager(context)
        val ttsFailures = mutableListOf<String>()

        for (l in langs) {
            val ttsId = if (l.code == "hi") "sherpa-tts-hin" else "sherpa-tts-en"
            val ttsDir = requireNotNull(manager.resolvedSpeechFolder(ttsId)).absolutePath
            val engine = SherpaTtsEngine(context, ttsDir)
            val init = engine.initialize()
            if (init is Result.Error) {
                Log.e(tag, "<<< TTS ${l.code} INIT FAIL: ${init.message}")
                ttsFailures += "${l.code}(init: ${init.message})"
                continue
            }
            val speak = engine.speak(l.sample)
            val ok = speak is Result.Success
            Log.i(tag, "<<< TTS ${l.code} speak=${speak.javaClass.simpleName} ${if (ok) "(PCM generated)" else "-> " + (speak as Result.Error).message}")
            if (!ok) ttsFailures += "${l.code}(speak: ${(speak as Result.Error).message})"
            engine.release()
        }

        val sttFailures = mutableListOf<String>()
        for (language in langs) {
            val spec = VoiceLanguage.asrSpec(language.code)
            val root = requireNotNull(manager.resolvedSpeechFolder(spec.id))
            val stt = TinyAsrEngine(context, root.absolutePath, spec)
            try {
                if (stt.initialize() !is Result.Success || stt.transcribe(ByteArray(32000)) != Result.Success("")) {
                    sttFailures += spec.id
                }
            } finally {
                stt.release()
            }
        }

        Log.i(tag, "==== END SPEECH TEST — ttsFailures=${ttsFailures.size} sttFailures=${sttFailures.size} ====")
        if (ttsFailures.isNotEmpty()) ttsFailures.forEach { Log.e(tag, "TTS FAIL: $it") }
        if (sttFailures.isNotEmpty()) sttFailures.forEach { Log.e(tag, "STT FAIL: $it") }
        assertTrue("TTS failures: ${ttsFailures.joinToString()}", ttsFailures.isEmpty())
        assertTrue("STT init failures: ${sttFailures.joinToString()}", sttFailures.isEmpty())
    }
}
