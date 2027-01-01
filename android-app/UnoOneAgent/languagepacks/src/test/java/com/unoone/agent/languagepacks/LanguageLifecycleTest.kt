package com.unoone.agent.languagepacks

import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class LanguageLifecycleTest {
    @Test fun englishInstallAndHindiRemovalRetainEnglishAsrAndWakeWord() {
        val manifest = LanguagePackCatalogLoader().parse(File("src/main/assets/language_packs.json").readText())
        val english = requireNotNull(manifest.find("en-IN-base"))
        assertTrue(english.requiredModelIds.containsAll(listOf("tinyasr-en", "sherpa-kws-en", "sherpa-tts-en")))
        assertTrue("tinyasr-en" in manifest.retainedDependencies("hi-IN-standard"))
        assertFalse("tinyasr-hi" in manifest.retainedDependencies("hi-IN-standard"))
        assertTrue("sherpa-kws-en" in manifest.retainedDependencies("hi-IN-standard"))
        assertFalse("sherpa-tts-hin" in manifest.retainedDependencies("hi-IN-standard"))
    }
    @Test fun cancellationCleansOwnerBeforeNextTransition() = runBlocking {
        val gate = LanguageOperationGate()
        val entered = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val first = launch {
            gate.run(onBegin = { order += "first" }, onFinish = { order += "cleanup" }) {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        entered.await()
        val second = launch { gate.run { order += "second" } }
        yield()
        assertEquals(listOf("first"), order)
        first.cancelAndJoin(); second.join()
        assertEquals(listOf("first", "cleanup", "second"), order)
    }
    @Test fun failureDoesNotStrandOperationOwner() = runBlocking {
        val gate = LanguageOperationGate()
        var clean = false
        try { gate.run(onFinish = { clean = true }) { error("failed") } } catch (_: IllegalStateException) { }
        assertTrue(clean)
        assertEquals("next", gate.run { "next" })
    }
}
