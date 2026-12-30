package com.unoone.agent.ui.chat

import com.unoone.agent.ReadAloudReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSpeakTest {
    private val reply = ReadAloudReply("current", "**Blue** boat.", 9L)

    @Test fun freshInstallReadsOnlyTheCurrentReplyByDefault() {
        assertEquals(listOf("Blue boat."), reply.playbackChunks(AUTO_SPEAK_DEFAULT, true, "current", 9L))
        assertTrue(reply.playbackChunks(AUTO_SPEAK_DEFAULT, false, "current", 9L).isEmpty())
    }

    @Test fun disabledOrHiddenChatStaysSilent() {
        assertTrue(reply.playbackChunks(false, true, "current", 9L).isEmpty())
        assertTrue(reply.playbackChunks(true, false, "current", 9L).isEmpty())
    }

    @Test fun wrongThreadOrCancelledGenerationStaysSilent() {
        for (thread in listOf(null, "", "other"))
            assertTrue(reply.playbackChunks(true, true, thread, 9L).isEmpty())
        assertTrue(reply.playbackChunks(true, true, "current", 10L).isEmpty())
    }

    @Test fun newReplyUsesTheManualSpeechPipeline() {
        assertEquals(listOf("Blue boat."), reply.playbackChunks(true, true, "current", 9L))
        val long = reply.copy(text = "One sentence. ".repeat(70))
        assertTrue(long.playbackChunks(true, true, "current", 9L).size > 1)
    }
}
