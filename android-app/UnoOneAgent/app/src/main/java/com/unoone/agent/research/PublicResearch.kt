package com.unoone.agent.research

import android.content.Context
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.life.QuickAnswers.Answer
import com.unoone.agent.privacy.OfflineOnly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object PublicResearch {
    private val command = Regex("""(?i)^(?:please )?(research|(?:the )?latest updates? (?:on|about)|(?:latest )?news (?:about|on))(?: (.*))?$""")
    private val privateTerms = Regex("""(?i)@|://|\b(my|our|mine|inbox|passwords?|passcodes?|otp|api keys?|account number|aadhaar number|private messages?|notes?|messages?|emails?|credit card|bank account|cvv|pin|passport|passphrase)\b|(?:\d[ -]?){9}""")
    private val clock = DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm 'IST'", Locale.ENGLISH)
        .withZone(ZoneId.of("Asia/Kolkata"))
    private fun match(said: String) = command.matchEntire(said.trim().replace(Regex("\\s+"), " ").trimEnd('?', '.', '!', ' '))
    fun accepts(said: String): Boolean = match(said) != null

    fun schedulable(said: String): Boolean {
        val topic = match(said)?.groupValues?.get(2) ?: return false
        return topic.length in 2..120 && Evidence.terms(topic).isNotEmpty() && !privateTerms.containsMatchIn(topic) &&
            !Regex("""(?i)\b(send|forward|delete|email|call|pay|transfer|book|open|post|buy|share|pin|passcode|cvv|password|notes?|reminders?|then)\b""").containsMatchIn(topic)
    }
    suspend fun route(context: Context, said: String): Answer? {
        val raw = com.unoone.agent.core.voice.SpokenCommand.light(said)
        val text = if (accepts(raw)) raw else com.unoone.agent.core.voice.SpokenCommand.clean(raw)
        if (!accepts(text)) return null
        if (com.unoone.agent.background.AgentTaskRuntime.isUnattended() && !schedulable(text)) {
            return Answer("I could not verify that as a public topic.", "I could not verify that as a public topic.", "web_research", false)
        }
        return try { handle(context, text) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { Answer("Public research unavailable. No conclusion drawn.", "I couldn't check public sources.", "web_research", false) }
    }

    suspend fun handle(context: Context, said: String): Answer? {
        val generation = GlobalTaskCancellation.generation
        return withContext(Dispatchers.IO) {
            lookup(said, { OfflineOnly.isOn(context) }, { Instant.now() }, ::download) {
                AgentRuntimeGate.isEnabled() && GlobalTaskCancellation.generation == generation
            }
        }
    }

    private class Offline : Exception()

    internal suspend fun lookup(
        said: String, offline: () -> Boolean, now: () -> Instant,
        fetch: suspend (String, () -> Unit) -> String, allowed: () -> Boolean = { true }
    ): Answer? {
        val (intent, topic) = match(said)?.destructured ?: return null
        val providers = mutableListOf<String>()
        fun answer(body: String, spoken: String = body, ok: Boolean = false): Answer {
            val notice = if (providers.isEmpty()) "" else OfflineOnly.onlineNotice(providers.joinToString(" and ")) + "\n"
            return Answer(notice + body + "\nPublic sources only; no private account access or cloud AI.", spoken, "web_research", ok)
        }
        val terms = Evidence.terms(topic)
        if (topic.length !in 1..180 || terms.isEmpty() || privateTerms.containsMatchIn(topic) || topic.any { it.isISOControl() }) {
            return answer("Please give a short public topic without personal details. I can't research private account data. Nothing was sent.")
        }
        val task = currentCoroutineContext()
        fun checkAccess() {
            task.ensureActive()
            if (!allowed()) throw CancellationException("Research stopped")
            if (offline()) throw Offline()
        }
        val issues = mutableListOf<String>()
        suspend fun <T> read(provider: String, endpoint: String, parse: (String) -> T): T? {
            checkAccess()
            providers += provider
            val value = try {
                val response = withTimeoutOrNull(6000) {
                    val request = currentCoroutineContext()
                    fetch(endpoint) { request.ensureActive(); checkAccess() }
                } ?: throw SocketTimeoutException()
                checkAccess()
                parse(response)
            } catch (e: CancellationException) { throw e }
            catch (e: Offline) { throw e }
            catch (_: SocketTimeoutException) { issues += "$provider timed out."; null }
            catch (_: Exception) { issues += "I couldn't retrieve or read $provider results."; null }
            checkAccess()
            return value
        }
        val query = URLEncoder.encode(topic, "UTF-8")
        try {
            val news = read("Google News", "https://news.google.com/rss/search?q=$query+when%3A7d&hl=en-IN&gl=IN&ceid=IN:en") {
                Evidence.headlines(it, terms, now())
            }
            if (news != null && news.isEmpty()) issues += "I found no matching dated headlines from the past seven days."
            val background = if (intent.equals("research", true)) {
                read("Wikipedia", "https://en.wikipedia.org/w/api.php?action=query&format=json&formatversion=2" +
                    "&generator=search&gsrnamespace=0&gsrlimit=3&gsrsearch=$query&prop=extracts%7Cpageprops" +
                    "&ppprop=disambiguation&exintro=1&explaintext=1&exchars=480&exlimit=3") {
                    Evidence.background(it, terms).also { hits -> if (hits.isEmpty()) issues += "No matching Wikipedia introduction found." }
                }?.firstOrNull()
            } else null
            checkAccess()
            val lines = mutableListOf<String>()
            val speech = mutableListOf<String>()
            fun cite(line: String, url: String) {
                lines += "$line\n$url"
                speech += line
            }
            if (background != null) cite("For background, Wikipedia (${background.title}): ${background.extract}", background.link)
            if (!news.isNullOrEmpty()) {
                val note = "These are headlines via Google News, not independently verified reports."
                lines += note
                speech += note
                val caution = Evidence.caution(news)
                if (caution != null) { lines += caution; speech += caution }
                news.forEach { cite("${it.publisher}, ${clock.format(it.time)}: “${it.title}”", it.link) }
            }
            val ok = lines.isNotEmpty()
            lines += issues
            speech += issues
            lines += "Lookup time: ${clock.format(now())}"
            return answer(lines.joinToString("\n\n"), speech.joinToString(" "), ok)
        } catch (_: Offline) {
            return answer(if (providers.isEmpty()) OfflineOnly.blocked("web research") else
                "Offline only is now on. I stopped research; earlier requests may already have been sent.")
        }
    }

    private suspend fun download(endpoint: String, guard: () -> Unit): String =
        com.unoone.agent.localbrain.PublicFeed.get(endpoint, guard)
}
