package com.unoone.agent.research

import android.content.Context
import com.unoone.agent.background.AgentTaskRuntime
import com.unoone.agent.core.runtime.AgentRuntimeGate
import com.unoone.agent.core.runtime.GlobalTaskCancellation
import com.unoone.agent.core.voice.SpokenCommand
import com.unoone.agent.life.QuickAnswers.Answer
import com.unoone.agent.localbrain.PublicFeed
import com.unoone.agent.privacy.OfflineOnly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.util.Locale

/** Resolve a name against an exact page or a provider-confirmed redirect. Never substitute a search hit. */
internal object PublicBiography {
    private val form = Regex("""(?i)^who (?:is|was) ([\p{L}][\p{M}\p{L}'-]{0,29}(?: [\p{L}][\p{M}\p{L}'-]{0,29}){1,4})$""")
    private val privateOrOther = Regex("""(?i)\b(?:me|i|my|mine|our|ours|your|you|his|her|their|the|a|an|this|that|it|in|on|of|at|from|with|next|last|today|now|current|new|best|first|latest|highest|calling|playing|winning|going|meeting|sending|messaging|contact|contacts|friend|family|mom|dad|mother|father|wife|husband|brother|sister|child|doctor|boss|manager|client|customer|colleague|calendar|messages?|mail|email|phone|whatsapp|inbox|notes?|passcode|password|otp|pin|account|number|address|reminder|and|then|or|call|open|send|delete|save|read|show|pay|search|tomorrow|yesterday|birthday|name|speaking|there|here|unknown)\b""")

    internal fun name(input: String): String? {
        if (input.length > 140 || input.any { it.isISOControl() }) return null
        val query = form.matchEntire(SpokenCommand.clean(input))?.groupValues?.get(1) ?: return null
        if (query.length !in 5..84 || privateOrOther.containsMatchIn(query)) return null
        return query.split(" ").joinToString(" ") { part ->
            if (part.all { !it.isLetter() || it.isUpperCase() }) part.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
            else part.replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
    }

    internal fun extract(requested: String, json: String): Pair<String, String>? {
        val query = Json.parseToJsonElement(json).jsonObject["query"]?.jsonObject ?: return null
        val page = query["pages"]?.jsonArray?.singleOrNull()?.jsonObject ?: return null
        if (page["ns"]?.jsonPrimitive?.intOrNull != 0 || "missing" in page ||
            page["pageprops"]?.jsonObject?.containsKey("disambiguation") == true) return null
        val id = page["pageid"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 } ?: return null
        val title = page["title"]?.jsonPrimitive?.content ?: return null
        if (title.length !in 2..145) return null
        var canonical = requested
        for (item in query["redirects"]?.jsonArray.orEmpty()) {
            if (item.jsonObject["from"]?.jsonPrimitive?.content != canonical) return null
            canonical = item.jsonObject["to"]?.jsonPrimitive?.content ?: return null
        }
        if (canonical != title) return null
        val text = page["extract"]?.jsonPrimitive?.content?.replace(Regex("""[\p{Cc}\p{Cf}\s]+"""), " ")?.trim() ?: return null
        if (text.length !in 35..1000 || text.contains("may refer to", true)) return null
        return text to "https://en.wikipedia.org/?curid=$id"
    }

    suspend fun route(app: Context, said: String): Answer? {
        if (AgentTaskRuntime.isUnattended() || OfflineOnly.isOn(app) || !OfflineOnly.readerEnabled(app)) return null
        val topic = name(said) ?: return null
        val stop = GlobalTaskCancellation.generation
        val endpoint = "https://en.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&redirects=1" +
            "&prop=extracts%7Cpageprops&ppprop=disambiguation&exintro=1&explaintext=1&exchars=480" +
            "&titles=" + URLEncoder.encode(topic, "UTF-8")
        val result = try {
            withContext(Dispatchers.IO) {
                extract(topic, PublicFeed.get(endpoint) {
                    if (GlobalTaskCancellation.generation != stop || !AgentRuntimeGate.isEnabled()) throw CancellationException()
                    check(!OfflineOnly.isOn(app) && OfflineOnly.readerEnabled(app))
                })
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
        if (result == null) {
            val message = "I couldn't verify that name on Wikipedia. Try the full spelling or ask “Search Google for $topic”."
            return Answer(message, message, "web_research", false)
        }
        val (summary, source) = result
        return Answer("According to Wikipedia, $summary\n\n$source\n" + OfflineOnly.onlineNotice("Wikipedia"),
            "According to Wikipedia, $summary", "web_research", true)
    }
}
