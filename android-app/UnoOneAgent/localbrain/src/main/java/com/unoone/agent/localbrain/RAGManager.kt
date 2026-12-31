package com.unoone.agent.localbrain

import com.unoone.agent.core.util.Logger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * RAG (Retrieval-Augmented Generation) Manager.
 *
 * Local context retrieval is offline. The web-search path is an **experimental, opt-in online
 * tool** — not part of the offline core. It scrapes DuckDuckGo's HTML endpoint with a tiny
 * zero-dependency parser and returns **attributed** results (title, URL, snippet, source domain).
 *
 * Known fragility: HTML scraping breaks silently when DDG changes markup. To bound that risk the
 * parser is per-result (title + url + snippet) and returns an empty list on any parse miss so the
 * caller surfaces "no results" instead of garbage. This is explicitly NOT marketed as
 * "world-class" — it is a best-effort optional lookup.
 */
object RAGManager {

    /** The owner's "Offline only" switch, checked inside every fetcher (set by the app; default allows). */
    @Volatile var networkAllowed: () -> Boolean = { true }
    private fun offline(): Boolean = runCatching { !networkAllowed() }.getOrDefault(true)

    /** One attributed search result. */
    data class WebResult(
        val title: String,
        val url: String,
        val snippet: String,
        val domain: String
    )

    /**
     * Performs an optional online DuckDuckGo HTML lookup and returns up to [maxResults]
     * attributed results (title, URL, snippet, source domain). Returns an empty list on any
     * network/parse failure so the caller can surface an explicit "no results" message rather
     * than empty/garbage text.
     */
    suspend fun fetchOnlineResults(query: String, maxResults: Int = 3): List<WebResult> = withContext(Dispatchers.IO) {
        if (offline()) return@withContext emptyList()
        try {
            Logger.i("RAGManager: Fetching online context")
            val encodedQuery = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://html.duckduckgo.com/html/?q=$encodedQuery")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            connection.connectTimeout = 5000
            connection.readTimeout = 5000

            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                Logger.w("RAGManager: Web search failed with status code $responseCode")
                return@withContext emptyList()
            }

            val html = connection.inputStream.use { drainBounded(it, MAX_FETCH_BYTES).toString(Charsets.UTF_8) }
            parseDuckDuckGoHtml(html, maxResults)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e("RAGManager: Online search error (perhaps offline?): ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /**
     * Back-compat String overload used by the `web_search` tool executor. Returns a formatted,
     * attributed block: one entry per result with title, domain, URL, and snippet. Empty string
     * when there are no results (the executor maps that to "No web results found").
     */
    suspend fun fetchOnlineContext(query: String): String {
        val results = fetchOnlineResults(query)
        return formatResults(query, results)
    }

    /** Upper bound on readable text returned per research page (keeps the brain prompt bounded). */
    const val MAX_RESEARCH_CHARS = 1600

    /**
     * In-depth research lane (owner 2026-11-15: web research "just like UnoOne Power"). Fetches
     * ONE public HTTPS page and returns bounded readable text (title + body). Hard honesty rules:
     * HTTPS-only, zero JavaScript execution, zero cookies, non-HTML content rejected, tiny pages
     * (< 80 chars of text) treated as unreadable so the caller degrades to the search snippet
     * instead of an invented answer. Returns null on ANY failure.
     */
    suspend fun fetchReadableText(url: String, maxChars: Int = MAX_RESEARCH_CHARS): String? = withContext(Dispatchers.IO) {
        if (offline()) return@withContext null
        try {
            if (!url.startsWith("https://", ignoreCase = true)) return@withContext null
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
            // HttpURLConnection refuses cross-protocol redirects, so the final connection URL
            // is still HTTPS; re-verify defensively anyway.
            connection.connectTimeout = 6000
            connection.readTimeout = 6000
            if (connection.responseCode !in 200..299) return@withContext null
            val contentType = connection.contentType ?: ""
            if (contentType.isNotBlank() && !contentType.startsWith("text/html") && !contentType.startsWith("text/plain")) {
                return@withContext null
            }
            val finalUrl = connection.url.toString()
            if (!finalUrl.startsWith("https://", ignoreCase = true)) return@withContext null
            val html = connection.inputStream.use { input ->
                // Bounded read: never load a multi-MB page into RAM. Round 1 (2026-11-16): this
                // lane still used ONE read(), the same Android truncation trap cured for the
                // news lane (a single read() returns a mid-body chunk on device). Drain in a loop.
                String(drainBounded(input, MAX_FETCH_BYTES), Charsets.UTF_8)
            }
            extractReadableFromHtml(html, maxChars)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Testable page-text extraction: drop script/style blocks, strip tags, decode entities,
     * collapse whitespace. Null when the readable body is too thin (JS-only or error page).
     */
        /**
     * 2026-11-15 owner: Research Brief engine. Deterministic key-finding extraction — scores each
     * sentence of a fetched page by query-token overlap, returns the top [max] sentences in their
     * ORIGINAL page order. Pure JVM; no network, no model. Never invents: only sentences the page
     * actually contains, trimmed to the read-lane's honesty (empty when no overlap).
     */
    fun keyFindings(query: String, page: String, max: Int = 2): List<String> {
        val term = Regex("""[\p{L}\p{M}\p{N}]+""")
        val tokens = term.findAll(query.lowercase()).map { it.value }.filter { it.length > 2 && it !in setOf("the","and","what","how","are","for","about","this","that","with","was","from") }.toSet()
        if (tokens.isEmpty() || page.isBlank()) return emptyList()
        val sentences = page.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }
            .filter { it.length in 30..400 }
        val scored = sentences.distinct().map { s ->
            val terms = term.findAll(s.lowercase()).map { it.value }.toSet()
            s to tokens.count { t -> t in terms || (t.length >= 4 && (t + "s") in terms) }
        }
            .filter { it.second > 0 }
            .takeIf { it.isNotEmpty() }
            ?: return emptyList()
        val picked = scored.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.length })
            .take(max).map { it.first }
        return picked.sortedBy { sentences.indexOf(it) }
    }


    internal fun extractReadableFromHtml(html: String, maxChars: Int = MAX_RESEARCH_CHARS): String? {
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            .find(html)?.groupValues?.get(1)?.let(::cleanHtml)
        val body = html
            .replace(Regex("<script\\b.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
            .replace(Regex("<style\\b.*?</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
            .replace(Regex("<[^>]*>"), " ")
            .let(::cleanHtml)
            .replace(Regex("\\s+"), " ")
            .trim()
        if (body.length < 80) return null
        val text = if (title.isNullOrBlank()) body else "$title. $body"
        return if (text.length > maxChars) text.take(maxChars) + "…" else text
    }

    /**
     * 2026-11-15 owner (live failure: "what's the top 3 latest news" answered with ONLY outlet
     * names — "CNN", "BBC" — because DDG's result TITLES for news queries are outlet homepages,
     * not stories). News asks deserve real headlines: this lane fetches Google News' free public
     * RSS (no key, read-only) — the top-stories feed, or the topic feed when the ask names a
     * subject ("news about cricket") — and returns numbered titles. An unavailable feed never becomes invented headlines. Returns null when not a news ask.
     */
    suspend fun fetchNewsTopStories(query: String, max: Int = 6): String? = withContext(Dispatchers.IO) {
        if (!isNewsAsk(query) || offline()) return@withContext null
        try {
            val (topic, limit) = newsRequest(query, max)
            val feedUrl = newsFeedUrl(topic, java.util.Locale.getDefault())
            val xml = PublicFeed.get(feedUrl) { check(!offline()) }
            val served = servedEdition(feedUrl)
            val titles = parseNewsHeadlines(xml, limit, keepPublisher = true)
            android.util.Log.i("UnoOneNews", "RSS parsed headline count=${titles.size}")
            if (titles.isEmpty()) null
            else titles.mapIndexed { i, t -> "${i + 1}. $t" }
                .joinToString(prefix = "Top stories from news.google.com${if (served.isBlank()) "" else " ($served edition)"}:\n", separator = "\n")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            android.util.Log.e("UnoOneNews", "RSS lane error: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Hard cap for any fetched body (page or feed). */
    const val MAX_FETCH_BYTES = 512 * 1024
    /** Overall time budget for draining one body. */
    const val MAX_DRAIN_MS = 15_000L

    /**
     * Drains [input] fully up to [cap] bytes with looped reads. A single `read()` on an
     * HttpURLConnection stream is NOT one-shot on Android (it returns whatever chunk is
     * buffered), so every fetch lane must go through this. Pure and JVM-tested with a
     * stream that deliberately returns small chunks.
     */
    internal fun drainBounded(
        input: java.io.InputStream,
        cap: Int,
        deadlineMs: Long = MAX_DRAIN_MS,
        nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        // The per-read socket timeout bounds one stalled read; this budget stops the loop from
        // starting ANOTHER read once it is spent, so a server that trickles bytes holds a lane
        // for at most the budget plus one read timeout (a read already blocked is not
        // interrupted). What arrived in time is returned; a thin body is treated as unreadable.
        val stopAt = nowMs() + deadlineMs
        while (out.size() < cap && nowMs() < stopAt) {
            val n = input.read(buffer, 0, minOf(buffer.size, cap - out.size()))
            if (n <= 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Google News RSS URL for the device's edition. [topic] null = top stories. The edition
     * is `hl=<lang>-<COUNTRY>&gl=<COUNTRY>&ceid=<COUNTRY>:<lang>` taken from [locale]; a
     * locale with no usable two-letter country falls back to the US English edition (stated,
     * not hidden: the header line of the result names the edition used).
     */
    internal fun newsFeedUrl(topic: String?, locale: java.util.Locale): String {
        val (lang, country) = newsEdition(locale)
        val edition = "hl=$lang-$country&gl=$country&ceid=$country:$lang"
        return if (topic.isNullOrBlank()) "https://news.google.com/rss?$edition"
        else "https://news.google.com/rss/search?q=${URLEncoder.encode(topic, "UTF-8")}&$edition"
    }

    /**
     * The edition Google served, read from the final feed URL's `ceid=<COUNTRY>:<lang>`
     * (falling back to `gl=`). Blank when the URL names none — then no edition is claimed.
     */
    internal fun servedEdition(finalUrl: String): String {
        val ceid = Regex("[?&]ceid=([A-Za-z]{2})(?::|%3A)", RegexOption.IGNORE_CASE).find(finalUrl)?.groupValues?.get(1)
        val gl = Regex("[?&]gl=([A-Za-z]{2})(?:&|$)").find(finalUrl)?.groupValues?.get(1)
        return (ceid ?: gl).orEmpty().uppercase(java.util.Locale.ROOT)
    }

    /** (language, COUNTRY) for the news edition; ("en", "US") when the locale has no country. */
    internal fun newsEdition(locale: java.util.Locale): Pair<String, String> {
        val country = locale.country.uppercase(java.util.Locale.ROOT)
        if (!Regex("[A-Z]{2}").matches(country)) return "en" to "US"
        val lang = locale.language.lowercase(java.util.Locale.ROOT)
        return (if (Regex("[a-z]{2,3}").matches(lang)) lang else "en") to country
    }

    /** News-ask detection — keep in sync with RuleBasedParser.isTimeSensitiveFactAsk. */
    private val newsWords = Regex("""(?i)\b(?:news|headlines?|top\s+stories)\b""")
    fun isNewsAsk(query: String): Boolean = newsWords.containsMatchIn(query)

    fun researchStatus(total: Int, readable: Int): String {
        require(total >= 0 && readable in 0..total)
        return "Readable page extracts: $readable of $total. Search listings only: ${total-readable}. Not independently verified."
    }

    // A bare headline request fetches the edition feed, never searches for "top 3 news".
    internal fun newsRequest(query: String, max: Int): Pair<String?, Int> {
        val clean = query.lowercase(java.util.Locale.ROOT).trim().trimEnd('?', '.', '!')
            .replace(Regex("""\s+"""), " ")
        val count = Regex("""\b(?:top |first |latest )?([1-9]|one|two|three|four|five|six)\s+(?:(?:latest|top|news)\s+)*(?:news|headlines?|stories)\b""")
            .find(clean)?.groupValues?.get(1)
        val requested = count?.toIntOrNull() ?: listOf("", "one", "two", "three", "four", "five", "six").indexOf(count.orEmpty())
        val limit = if (requested > 0) minOf(requested, max) else max
        val generic = Regex("""(?:please|give|show|read|tell|me|what|is|are|what's|the|today'?s?|current|breaking|latest|top|first|news|headlines?|stories|[1-9]|one|two|three|four|five|six)""")
        // Split once per token to avoid ambiguous repetitions on long dictated sentences.
        val topic = clean.replace(Regex("""^(?:(?:please|give me|show me|read me|tell me|what is|what are|what's|the|today'?s?|current|breaking|latest|top|first|[1-9]|one|two|three|four|five|six) )+"""), "")
            .replace(Regex("""^(?:news|headlines?|stories) (?:on |about |in |from |for )?"""), "").trim()
        return (if (clean.split(' ').all { generic.matches(it) }) null else topic.ifBlank { null }) to limit
    }

    /**
     * Testable RSS headline extraction: `<item><title>…</title>`, CDATA-aware, Google News'
     * trailing "- Source" stripped, deduped, order-preserving. Never invents — only titles the
     * feed actually contains; < 10 chars (ads, "Home", etc.) are dropped.
     */
    internal fun parseNewsHeadlines(xml: String, max: Int = 6, keepPublisher: Boolean = false): List<String> {
        val out = mutableListOf<String>()
        Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(xml)
            .forEach { item ->
                if (out.size >= max) return out
                val rawTitle = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL))
                    .find(item.groupValues[1])?.groupValues?.get(1) ?: return@forEach
                val text = rawTitle.trim()
                    .replace(Regex("<!\\[CDATA\\[(.*?)]]>", setOf(RegexOption.DOT_MATCHES_ALL)), "$1")
                    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                    .replace("&quot;", "\"").replace("&#39;|&apos;".toRegex(), "'")
                    .replace("&nbsp;", " ").replace(Regex("\\s+"), " ")
                    .trim()
                    .let { if (!keepPublisher && it.contains(" - ")) it.substringBeforeLast(" - ") else it }
                    .trim()
                if (text.length >= 10 && out.none { it.equals(text, ignoreCase = true) }) {
                    out.add(text)
                }
            }
        return out.take(max)
    }

    /** Parses DuckDuckGo HTML results into attributed [WebResult]s without external libs. */
    internal fun parseDuckDuckGoHtml(html: String, maxResults: Int): List<WebResult> {
        val results = mutableListOf<WebResult>()
        var cursor = 0
        // Each organic result lives in a <div class="result ..."> block. Walk by result blocks so
        // title/url/snippet stay associated, instead of scanning each field independently.
        while (cursor < html.length && results.size < maxResults) {
            val blockStart = html.indexOf("class=\"result ", cursor)
            if (blockStart == -1) break
            // Metadata often contains nested divs before the snippet.
            val blockEnd = html.indexOf("class=\"result ", blockStart + 1).let { if (it == -1) html.length else it }

            val block = html.substring(blockStart, blockEnd.coerceAtLeast(blockStart))

            val title = extractFirst(block, "class=\"result__a\"", "</a>")?.let(::cleanHtml) ?: ""
            val rawHref = extractAttribute(block, "class=\"result__a\"", "href")
            val url = decodeDuckDuckGoUrl(rawHref)
            val snippet = extractFirst(block, "class=\"result__snippet\"", "</a>")?.let(::cleanHtml)
                ?: extractFirst(block, "class=\"result__snippet\"", "</td>")?.let(::cleanHtml)
                ?: ""

            // Require at least a title or a url so empty/broken blocks are skipped.
            if (!block.substringBefore('>').contains("result--ad") && hostOf(url).isNotBlank() &&
                (url.startsWith("https://") || url.startsWith("http://")) && results.none { it.url == url }) {
                results.add(
                    WebResult(
                        title = title.ifBlank { "(untitled)" },
                        url = url,
                        snippet = snippet,
                        domain = hostOf(url)
                    )
                )
            }
            cursor = blockEnd
        }
        return results
    }

    internal fun formatResults(query: String, results: List<WebResult>): String {
        if (results.isEmpty()) return ""
        return results.withIndex().joinToString("\n\n") { (i, r) ->
            buildString {
                append("[${i + 1}] ${r.title}")
                if (r.domain.isNotBlank()) append(" — $r.domain")
                append("\nURL: ${r.url.ifBlank { "(unavailable)" }}")
                if (r.snippet.isNotBlank()) append("\n${r.snippet}")
            }
        }
    }

    /** Extracts the text between the next occurrence of [marker]'s `>` and [endTag]. */
    private fun extractFirst(block: String, marker: String, endTag: String): String? {
        val markerIdx = block.indexOf(marker)
        if (markerIdx == -1) return null
        val start = block.indexOf(">", markerIdx)
        if (start == -1) return null
        val end = block.indexOf(endTag, start + 1)
        if (end == -1) return null
        return block.substring(start + 1, end)
    }

    /** Extracts the value of [attr] from the first tag containing [marker]. */
    private fun extractAttribute(block: String, marker: String, attr: String): String? {
        val markerIdx = block.indexOf(marker)
        if (markerIdx == -1) return null
        val tagEnd = block.indexOf(">", markerIdx)
        if (tagEnd == -1) return null
        val start = block.lastIndexOf('<', markerIdx)
        if (start < 0) return null
        val tag = block.substring(start, tagEnd)
        val attrIdx = tag.indexOf("$attr=\"")
        if (attrIdx == -1) return null
        val valueStart = attrIdx + attr.length + 2
        val valueEnd = tag.indexOf("\"", valueStart)
        if (valueEnd == -1) return null
        return tag.substring(valueStart, valueEnd)
    }

    /**
     * DuckDuckGo result links are redirects of the form `//duckduckgo.com/l/?uddg=<ENCODED URL>&…`.
     * Decode the `uddg` param to the real target URL. Falls back to the raw href on any failure.
     */
    private fun decodeDuckDuckGoUrl(href: String?): String {
        if (href.isNullOrBlank()) return ""
        val h = if (href.startsWith("//")) "https:$href" else href
        val uddg = h.substringAfter("uddg=", "").substringBefore("&")
        if (uddg.isNotBlank()) {
            return runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(uddg)
        }
        return h
    }

    /** Best-effort registered domain (host without `www.`). Empty for invalid/relative URLs. */
    private fun hostOf(url: String): String {
        if (url.isBlank()) return ""
        return runCatching {
            val host = URL(url).host
            if (host.startsWith("www.")) host.substring(4) else host
        }.getOrDefault("")
    }

    private fun cleanHtml(raw: String): String =
        raw.replace(Regex("<[^>]*>"), "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#x27;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()

}
