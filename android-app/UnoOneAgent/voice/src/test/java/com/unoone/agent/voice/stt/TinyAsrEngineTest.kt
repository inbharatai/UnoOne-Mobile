package com.unoone.agent.voice.stt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class TinyAsrEngineTest {
    @Test fun littleEndianPcmUsesSignedSixteenBitScaling() {
        val pcm = byteArrayOf(0, -128, 0, 0, 0, 64, -1, 127)
        assertArrayEquals(floatArrayOf(-1f, 0f, 0.5f, 32767f / 32768f),
            TinyAsrEngine.pcmToFloat(pcm), 0f)
    }

    @Test fun joinsPunctuationAcrossChunksAndPreservesNativeScript() {
        val json = """[[{"text":"नमस्ते"},{"text":"।","join":true}],[],[{"text":"आज"},{"text":"क्या"},{"text":"है"},{"text":"?","join":true}]]"""
        assertEquals("नमस्ते। आज क्या है?", TinyAsrEngine.transcript(json))
    }

    @Test fun silenceProducesAnEmptyTranscript() {
        assertEquals("", TinyAsrEngine.transcript("[]"))
    }
}
