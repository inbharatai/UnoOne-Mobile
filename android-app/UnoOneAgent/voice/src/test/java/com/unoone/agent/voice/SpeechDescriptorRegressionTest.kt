package com.unoone.agent.voice

import com.unoone.agent.modelmanager.ModelDescriptor
import com.unoone.agent.modelmanager.ModelType
import com.unoone.agent.voice.stt.SpeechModelIntegrity
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SpeechDescriptorRegressionTest {
    private val root = File("/models")
    private val canonical = ModelDescriptor("tinyasr-en", "speech/asr", ModelType.asr, "v1", files = emptyList())

    @Test fun sharedFolderAliasDoesNotRejectCanonicalAsr() {
        val models = listOf(canonical, canonical.copy(id = "language-pack-en-asr"))
        assertEquals(canonical, SpeechModelIntegrity.selectDescriptor(models, root, File(root, "speech/asr"), ModelType.asr, "tinyasr-en"))
    }

    @Test fun rejectsAsrAsWakeModelAndWrongLanguage() {
        val dir = File(root, "speech/asr")
        assertNull(SpeechModelIntegrity.selectDescriptor(listOf(canonical), root, dir, ModelType.kws, null))
        assertNull(SpeechModelIntegrity.selectDescriptor(listOf(canonical), root, dir, ModelType.asr, "tinyasr-hi"))
    }

    @Test fun wrongPathTypeAndDuplicateCanonicalIdFailClosed() {
        assertNull(SpeechModelIntegrity.selectDescriptor(listOf(canonical), root, File(root, "other"), ModelType.asr, "tinyasr-en"))
        assertNull(SpeechModelIntegrity.selectDescriptor(listOf(canonical), root, File(root, "speech/asr"), ModelType.tts, "tinyasr-en"))
        assertNull(SpeechModelIntegrity.selectDescriptor(listOf(canonical, canonical), root, File(root, "speech/asr"), ModelType.asr, "tinyasr-en"))
    }
}
