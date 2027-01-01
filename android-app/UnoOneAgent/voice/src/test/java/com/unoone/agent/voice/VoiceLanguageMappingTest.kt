package com.unoone.agent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the language-to-runtime path mapping without Android or native dependencies. */
class VoiceLanguageMappingTest {

    @Test
    fun englishUsesEnglishTinyAsr() {
        val asr = VoiceLanguage.asrSpec("en")
        assertEquals("speech/shared/tinyasr-en", asr.folder)
        assertEquals("en-ru-uk.tzf", asr.modelFile)
        assertEquals("en", asr.language)
        assertEquals("speech/languages/en-IN/tts", VoiceLanguage.ttsFolder("en"))
    }

    @Test
    fun hindiUsesHindiTinyAsr() {
        val asr = VoiceLanguage.asrSpec("hi")
        assertEquals("speech/shared/tinyasr-hi", asr.folder)
        assertEquals("hi-mr-ur.tzf", asr.modelFile)
        assertEquals("hi", asr.language)
    }

    @Test
    fun hindiUsesItsOfflineTtsFolder() {
        assertEquals("speech/languages/hi-IN/tts", VoiceLanguage.ttsFolder("hi"))
    }

    @Test
    fun kwsFolderUsesSharedVadPath() {
        assertEquals("speech/shared/sherpa-kws-en", VoiceLanguage.KWS_FOLDER)
    }

    @Test
    fun normalizeFallsBackToEnglishForUnknownOrBlank() {
        assertEquals("en", VoiceLanguage.normalize(null))
        assertEquals("en", VoiceLanguage.normalize(""))
        assertEquals("en", VoiceLanguage.normalize("   "))
        assertEquals("en", VoiceLanguage.normalize("xyz"))
        assertEquals("en", VoiceLanguage.normalize("fr"))
        assertEquals("hi", VoiceLanguage.normalize("hi"))
        assertEquals("en", VoiceLanguage.normalize("ml"))
    }

    @Test
    fun supportedListIsEnglishAndHindiOnly() {
        val codes = VoiceLanguage.SUPPORTED.map { it.code }
        assertEquals(listOf("en", "hi"), codes)
    }

    @Test
    fun displayNameIsHumanReadable() {
        assertEquals("English", VoiceLanguage.displayName("en"))
        assertEquals("Hindi", VoiceLanguage.displayName("hi"))
        assertEquals("English", VoiceLanguage.displayName("ml"))
        assertNotEquals("en", VoiceLanguage.displayName("hi"))
    }

    @Test
    fun everySupportedLanguageHasAnIndianLocaleAndNativeTestPhrase() {
        val expected = mapOf(
            "en" to "en-IN",
            "hi" to "hi-IN"
        )
        VoiceLanguage.SUPPORTED.forEach { language ->
            assertEquals(expected.getValue(language.code), VoiceLanguage.localeTag(language.code))
            assertTrue(VoiceLanguage.testPhrase(language.code).isNotBlank())
        }
    }

    @Test
    fun languageTagsSelectTheSameModelAsTheirShortCodes() {
        assertEquals(VoiceLanguage.asrSpec("en"), VoiceLanguage.asrSpec("en-IN"))
        assertEquals(VoiceLanguage.asrSpec("hi"), VoiceLanguage.asrSpec("hi-IN"))
        assertEquals(VoiceLanguage.asrSpec("en"), VoiceLanguage.asrSpec(null))
        assertTrue(VoiceLanguage.isSupported("hi"))
    }

    @Test
    fun hindiHasANonEnglishNativeWakeCue() {
        assertEquals("Yes, I'm listening.", VoiceLanguage.wakeCue("en"))
        val cue = VoiceLanguage.wakeCue("hi")
        assertTrue(cue.isNotBlank())
        assertNotEquals("Hindi wake cue must not fall back to English", VoiceLanguage.wakeCue("en"), cue)
    }

    @Test
    fun explicitVoiceCommandsSelectEnglishOrHindi() {
        listOf(
            "Speak in Hindi",
            "Hindi mein bolo",
            "Hindi mein jawab do",
            "अब हिंदी में बोलो"
        ).forEach { assertEquals(it, "hi", VoiceLanguage.requestedFromCommand(it)) }
        listOf(
            "Speak in English",
            "English mein bolo",
            "इंग्लिश में बोलो"
        ).forEach { assertEquals(it, "en", VoiceLanguage.requestedFromCommand(it)) }
    }

    @Test
    fun languageMentionsWithoutAnExplicitChangeDoNotSwitch() {
        listOf(
            "Translate this Hindi sentence",
            "Open the English calendar",
            "Send a message saying Hindi class is cancelled",
            "What is the Hindi word for calendar?"
        ).forEach { assertEquals(it, null, VoiceLanguage.requestedFromCommand(it)) }
    }

    @Test
    fun explicitLanguageRequestCanFollowAnActionWithoutDiscardingIt() {
        val trailing = VoiceLanguage.extractRequest(
            "calendar kholo aur Hindi mein jawab do"
        )
        assertEquals("hi", trailing?.code)
        assertEquals("calendar kholo", trailing?.remainingCommand)

        val leading = VoiceLanguage.extractRequest(
            "अब हिंदी में बोलो और स्क्रीन पढ़ो"
        )
        assertEquals("hi", leading?.code)
        assertEquals("स्क्रीन पढ़ो", leading?.remainingCommand)
    }
}
