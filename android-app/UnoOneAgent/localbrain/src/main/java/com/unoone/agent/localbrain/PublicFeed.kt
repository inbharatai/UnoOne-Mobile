package com.unoone.agent.localbrain

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.net.SocketTimeoutException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

/** Only the fixed public providers below. No browser login, redirects or model-supplied host. */
object PublicFeed {
    private val providers = setOf("news.google.com", "en.wikipedia.org",
        "geocoding-api.open-meteo.com", "api.open-meteo.com")

    internal suspend fun <T> retryRead(guard: () -> Unit, fetch: suspend (Int) -> T): T {
        currentCoroutineContext().ensureActive()
        guard()
        return try { fetch(0) }
        catch (e: SSLException) { throw e }
        catch (_: IOException) {
            // A stale pooled connection or a transient radio handover may interrupt a GET.
            // No retries on invalid content, access denial, certificate errors or cancellation.
            delay(300)
            guard()
            currentCoroutineContext().ensureActive()
            fetch(1)
        }
    }

    /** Run on IO. Apply the caller's cancellation and network policy to every read. */
    suspend fun get(endpoint: String, guard: () -> Unit): String {
        val target = URL(endpoint)
        require(target.protocol == "https" && target.host in providers && target.userInfo == null &&
            target.port == -1 && target.ref == null)
        return retryRead(guard) { attempt ->
            val task = currentCoroutineContext()
            suspendCancellableCoroutine { pending ->
                val connection = target.openConnection() as HttpsURLConnection
                pending.invokeOnCancellation { runCatching { connection.disconnect() } }
                val result = runCatching {
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    connection.connectTimeout = 3500
                    connection.readTimeout = 3500
                    connection.setRequestProperty("User-Agent", "UnoOneMobile/0.13 (https://github.com/inbharatai/UnoOne-Mobile)")
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    connection.setRequestProperty("Accept", if (target.host == "news.google.com")
                        "application/rss+xml, application/xml, text/xml" else "application/json")
                    if (attempt > 0) connection.setRequestProperty("Connection", "close")
                    task.ensureActive()
                    guard()
                    val status = connection.responseCode
                    if (status in listOf(408, 502, 503, 504)) throw IOException("Transient HTTP error")
                    check(status == 200) { "Public provider HTTP $status" }
                    val deadline = System.nanoTime() + 6_000_000_000L
                    val output = ByteArrayOutputStream()
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            task.ensureActive()
                            guard()
                            if (System.nanoTime() > deadline) throw SocketTimeoutException()
                            val count = input.read(buffer)
                            if (count < 0) break
                            require(output.size() + count <= 512 * 1024) { "Public response too large" }
                            output.write(buffer, 0, count)
                        }
                    }
                    task.ensureActive()
                    guard()
                    output.toString("UTF-8")
                }
                runCatching { connection.disconnect() }
                pending.resumeWith(result)
            }
        }
    }
}
