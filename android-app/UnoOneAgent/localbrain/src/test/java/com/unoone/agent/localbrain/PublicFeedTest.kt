package com.unoone.agent.localbrain

import java.io.IOException
import javax.net.ssl.SSLException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PublicFeedTest {
    @Test fun headlineCountAndSubject() {
        assertEquals(null to 3, RAGManager.newsRequest("top 3 news", 6))
        assertEquals(null to 3, RAGManager.newsRequest("Tell me the top three headlines today?", 6))
        assertEquals("space" to 2, RAGManager.newsRequest("latest 2 news about space", 6))
        assertEquals("pune" to 6, RAGManager.newsRequest("news in Pune", 6))
        assertEquals(null to 6, RAGManager.newsRequest("top 9 news", 6))
    }

    @Test fun failedConnectionGetsOneFreshAttempt() = runBlocking {
        var calls = 0
        val result = PublicFeed.retryRead({}) { attempt ->
            calls++
            if (attempt == 0) throw IOException("interrupted")
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(2, calls)
    }

    @Test fun noRetryWhenOfflineOrCertificateRejected() {
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking { PublicFeed.retryRead<Unit>({ check(calls == 0) }) { calls++; throw IOException() } }
        }
        assertEquals(1, calls)
        assertThrows(SSLException::class.java) {
            runBlocking { PublicFeed.retryRead<Unit>({}) { calls++; throw SSLException("certificate") } }
        }
        assertEquals(2, calls)
    }
}
