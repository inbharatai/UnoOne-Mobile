package com.unoone.agent.voice

import org.junit.Assert.*
import org.junit.Test

class SpeechReviewTest {
    @Test fun suggestsNamesForClippedAndCompleteQuestions() {
        assertEquals("Who is Mahatma Gandhi?", VoiceVocabulary.suggest("MAHAMMAGONDE"))
        assertEquals("Who was Mahatma Gandhi?", VoiceVocabulary.suggest("WHO WAS MAHAT MAGANDI"))
        assertEquals("Who is Swami Vivekananda?", VoiceVocabulary.suggest("WHO IS SWAMI VIVI CANANDA"))
        assertNull(VoiceVocabulary.suggest("Who is Mohan Gandhi"))
    }

    @Test fun explicitQuestionsAllowClippedConsonantsButNeverCompleteArbitraryCommands() {
        assertEquals("Who is Mahatma Gandhi?", VoiceVocabulary.suggest("WHO IS MAHAGONVI"))
        assertEquals("Who is Mahatma Gandhi?", VoiceVocabulary.suggest("WHO IS MARK MAGONDE"))
        assertNull(VoiceVocabulary.suggest("MARKMAGONDE"))
        assertNull(VoiceVocabulary.suggest("Who is Mark Twain"))
        assertNull(VoiceVocabulary.suggest("Who is Martin Luther"))
        assertNull(VoiceVocabulary.suggest("Who is Michael Jordan"))
        assertNull(VoiceVocabulary.suggest("call mark magonde"))
    }

    @Test fun ambiguousAppCommandsRequireEditingAndContractionsRemainUnderstandable() {
        for (text in listOf("Open female", "OPENED FEMALE", "Open   she male.")) {
            assertEquals(SpeechReview(text, null), VoiceVocabulary.review(text, false, true))
        }
        assertEquals("Open WhatsApp", VoiceVocabulary.suggest("open what's up"))
        assertEquals("Open WhatsApp", VoiceVocabulary.suggest("Open what’s up!"))
        assertNull(VoiceVocabulary.suggest("What's up"))
        assertNull(VoiceVocabulary.suggest("Open what's up and send a message"))
    }

    @Test fun appReviewPreservesTheOriginalTranscript() {
        val review = VoiceVocabulary.review("OPEN J MAIL", always = false, english = true)!!
        assertEquals("OPEN J MAIL", review.heard)
        assertEquals("Open Gmail", review.suggestion)
        assertEquals("Open Google Maps", VoiceVocabulary.suggest("OPEN GUGLE MAPS"))
        assertNull(VoiceVocabulary.suggest("Open mail"))
        assertNull(VoiceVocabulary.suggest("Open my mail"))
    }

    @Test fun neverSuggestAnActionFromANameOrAnUnrelatedCommand() {
        listOf("Gmail", "Open Gmail", "Open Google Pay", "Who is Mahatma Gandhi", "Open GMail then draft a message",
            "Open Gmail and send an email", "Open 911", "What is eight plus eight", "My code is 12345",
            "Remember my name", "Who is Michael Jordan", "Remind me to call Gandhi", "Open Gmail at eight",
            "x".repeat(4096)).forEach { assertNull(it, VoiceVocabulary.suggest(it)) }
    }

    @Test fun alwaysReviewPreservesUnknownWordsAndRespectsControlCommands() {
        assertEquals("A local name", VoiceVocabulary.review("A local name", true, true)?.heard)
        assertNull(VoiceVocabulary.review("A local name", false, true))
        assertNull(VoiceVocabulary.review("OPEN J MAIL", false, false))
        for (control in listOf("", "Stop", "Uno, cancel", "रुको")) {
            assertNull(VoiceVocabulary.review(control, true, true))
        }
    }
}
