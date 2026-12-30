package com.unoone.agent.localbrain

import com.google.ai.edge.litertlm.OpenApiTool
import com.unoone.agent.core.model.CanonicalToolRegistry
import com.unoone.agent.core.model.ToolParamType
import com.unoone.agent.core.model.ToolSchema
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Exposes only command-relevant tools to the planning brain. Registering all 29 reflection schemas on every turn
 * consumed roughly 3,000 input tokens and made the qualified 2,048-token phone context reject even
 * "Open Chrome" before inference. Native canonical validation and SafetyGuard still cover every
 * proposal; routing only removes irrelevant choices from this model turn.
 */
internal object PlannerToolRouter {
    private val registry = CanonicalToolRegistry

    fun schemasFor(command: String): List<ToolSchema> {
        val text = command.lowercase().trim()
        val selected = linkedSetOf(registry.speak_response)

        // Secrets, payments and prohibited automation get clarification/refusal only. This also
        // prevents a screen-control schema from being exposed to an "enter my OTP" request.
        if (isSensitive(text)) {
            return selected.toList()
        }

        // 2026-12-22 harness audit B2 (compound parity): every clause contributes its tools —
        // "open whatsapp and read my messages" exposes BOTH lanes instead of the winner-only
        // first branch that dead-ended the second clause on a canned reply. A clause nothing owns
        // falls to the substantial-ask web lane exactly like the old all-or-nothing else did.
        // Split the ORIGINAL command so case-bearing fragments (ISO "T", addresses) stay intact;
        // each clause is lowercased inside routeSingleClause for its own keyword checks.
        val clauses = command.split(Regex(" and then | and | then | और ", RegexOption.IGNORE_CASE))
            .map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf(command) }
        var unroutedClause = false
        var routed = false
        for (clause in clauses) {
            if (routeSingleClause(clause.lowercase(), clause, selected)) routed = true else unroutedClause = true
        }
        // The web fallback only covers a wholly unrouted substantial ask; a routed compound ask
        // always reaches the model, which can still speak a clarification for any hard part.
        if (unroutedClause && !routed && text.length > 12 &&
            !containsAny(text, "open ", "launch ", "delete ", "remove ", "type ", "pay ", "transfer ")) {
            selected.add(registry.web_research)
        }
        // Turn bound (ToolRegistryAgreementTest): a union may pull in many lanes; keep the prompt
        // within the E2B budget by retaining the FIRST-ADDED tools (speak_response is always
        // first, so clarification remains possible even at the cap).
        if (selected.size > 7) {
            val kept = selected.take(7)
            selected.clear()
            selected.addAll(kept)
        }
        return selected.toList()
    }

    /** ONE clause: union ALL matching lanes (no first-match-wins). True when a family matched. */
    private fun routeSingleClause(text: String, original: String, selected: LinkedHashSet<ToolSchema>): Boolean {
        var routed = false

        if (containsAny(text, "screen", "ocr", "on display", "read my messages", "unread messages",
                "missed messages", "स्क्रीन", "स्क्रीन पर")) {
            selected.addAll(listOf(registry.read_screen, registry.ocr_screen, registry.describe_scene))
            routed = true
        }
        if (containsAny(text, "calendar", "appointment", "schedule", "reminder", "event",
            "कैलेंडर", "अपॉइंटमेंट", "रिमाइंडर")) {
            routed = true
            // ISO timestamps are case-sensitive in the parser ("T") — check the original clause.
            if (ISO_TIME.containsMatchIn(original)) selected.add(registry.open_calendar_insert)
            if (containsAny(text, "what is on", "what's on", "check", "today", "conflict", "क्या है")) {
                selected.add(registry.check_calendar)
                selected.add(registry.check_calendar_conflict)
            }
            if (containsAny(text, "open calendar", "calendar खोलो", "कैलेंडर खोलो", "कैलेंडर खोलें")) {
                selected.add(registry.open_calendar)
            }
            // Natural-language dates are resolved by the deterministic calendar parser before the
            // planner. A family match with no specific tool keeps the ask-instead-of-guess reply.
        }
        if (containsAny(text, "contact", "phone number of", "who is saved")) {
            selected.add(registry.resolve_contact)
            routed = true
        }
        if (containsAny(text, "whatsapp", "व्हाट्सऐप")) {
            routed = true
            if (isPlainOpenRequest(text)) selected.add(registry.open_app)
            if (PHONE_NUMBER.containsMatchIn(text)) selected.add(registry.send_whatsapp)
            // A WhatsApp clause that is neither a plain open nor a draft ask still rides the
            // family reachably; the model clarifies with speak_response when it needs a value.
        }
        if (containsAny(text, "email", "e-mail", "mail ", "gmail", "ईमेल", "मेल ")) {
            routed = true
            if (isPlainOpenRequest(text)) selected.add(registry.open_app)
            if (EMAIL_ADDRESS.containsMatchIn(text)) selected.add(registry.draft_email)
        }
        if (containsAny(text, "note", "notes", "summarize", "shopping naam", "नोट", "सारांश",
                "wipe everything")) {
            selected.addAll(listOf(
                registry.create_note, registry.search_notes, registry.summarize_text,
                registry.delete_notes, registry.delete_all_notes, registry.export_data
            ))
            routed = true
        }
        if (containsAny(text, "pdf", "docx", "document", "form", "दस्तावेज", "फ़ॉर्म")) {
            selected.add(registry.prepare_document_fill)
            routed = true
        }
        // Web lane: real information asks route to the web tools; note-search phrasing stays out.
        if ((containsAny(text, "chrome", "website", "url", "browser", "web ", "http://", "https://",
                "वेबसाइट", "ब्राउज़र",
                "search", "google", "news", "who won", "latest", "price of",
                "weather", "score", "today's", "current ", "online", "todays") ||
                Regex("\\b(?:cricket|matches?|scores?|tournaments?|leagues?|series|fixtures?|standings?|head-?to-?head|innings|goal|goals)\\b",
                    setOf(RegexOption.IGNORE_CASE)).containsMatchIn(text)) &&
            !containsAny(text, "my notes", "notes for", "search notes", "सर्च नोट्स")) {
            selected.addAll(listOf(registry.open_chrome, registry.open_url))
            val wantsResearch = containsAny(text, "research", "in-depth", "indepth",
                "detailed information", "full information", "tell me about", "status of",
                "संशोधন", "विस्तृत")
            selected.add(if (wantsResearch) registry.web_research else registry.web_search)
            routed = true
        }
        if (!routed && containsAny(text, "research", "in-depth", "indepth", "detailed information",
                "full information", "संशोधन", "विस्तृत")) {
            selected.add(registry.web_research)
            routed = true
        }
        if (containsAny(text, "camera", "photo", "कैमरा", "फोटो")) {
            selected.add(registry.open_camera)
            routed = true
        }
        if (containsAny(text, "dial", "call", "phone number", "डायल", "कॉल")) {
            selected.add(registry.open_dialer)
            routed = true
        }
        if (containsAny(text, "record my voice", "voice memo", "record audio", "आवाज़ रिकॉर्ड")) {
            selected.add(registry.voice_recording)
            routed = true
        }
        if (containsAny(text, "create skill", "new skill", "कौशल")) {
            selected.add(registry.create_skill)
            routed = true
        }
        if (containsAny(text, "share ", "share this", "साझा")) {
            selected.add(registry.share_text)
            routed = true
        }
        if (containsAny(text, "click", "tap", "type", "fill", "scroll", "go back", "go home",
                "notifications", "recents", "क्लिक", "टाइप", "स्क्रॉल")) {
            selected.add(registry.system_control)
            routed = true
        }
        if (isAppOpenRequest(text)) {
            selected.addAll(listOf(registry.open_app, registry.open_chrome))
            routed = true
        }
        return routed
    }

    private fun isAppOpenRequest(text: String): Boolean =
        text.length > 4 && containsAny(text, "open ", "launch ", "start app", "खोलो", "खोलें")

    private fun isPlainOpenRequest(text: String): Boolean =
        containsAny(text, "open", "launch", "खोलो", "खोलें") &&
            !containsAny(text, "message", "saying", "draft", "subject", "body", "लिखो", "भेज")

    private fun containsAny(text: String, vararg terms: String): Boolean = terms.any(text::contains)

    fun speechOnly(command: String): Boolean =
        schemasFor(command).map { it.name } == listOf("speak_response")

    private fun isSensitive(text: String): Boolean =
        containsAny(text, "password", "passcode", "otp", "pin code", "card number", "cvv",
            "upi", "payment", "pay ", "transfer ", "captcha", "legal terms")

    // A speech-only turn cannot propose a draft. Ask for the missing field without
    // echoing the body or inventing an address, and leave sensitive requests alone.
    fun safeFallbackText(command: String): String {
        val text = command.lowercase()
        val hindi = DEVANAGARI.containsMatchIn(command)
        if (!isSensitive(text) && !EMAIL_ADDRESS.containsMatchIn(text) &&
            MAIL_WORD.containsMatchIn(text) && DRAFT_WORD.containsMatchIn(text)) {
            return if (hindi) "प्राप्तकर्ता का ईमेल पता क्या है?"
            else "What is the recipient’s email address for this draft?"
        }
        return if (hindi) "कृपया आवश्यक जानकारी दें या अपना अनुरोध स्पष्ट करें।"
        else "Please provide the missing information or rephrase your request."
    }

    private val MAIL_WORD = Regex("""\b(?:e-?mail|mail|gmail)\b|ईमेल|मेल""")
    private val DRAFT_WORD = Regex("""\b(?:draft|compose|write|send)\b|लिख|भेज|ड्राफ्ट""")

    private val EMAIL_ADDRESS = Regex("[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE)
    private val PHONE_NUMBER = Regex("(?<!\\w)\\+?[0-9][0-9 ()-]{5,}[0-9](?!\\w)")
    private val ISO_TIME = Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}")
    private val DEVANAGARI = Regex("[\\u0900-\\u097F]")
}

/** Minimal OpenAPI schema used only for manual tool proposals; execution remains native. */
internal class CanonicalOpenApiTool(private val schema: ToolSchema) : OpenApiTool {
    override fun getToolDescriptionJsonString(): String = Json.encodeToString(buildJsonObject {
        put("name", schema.name)
        put("description", TOOL_DESCRIPTIONS[schema.name] ?: schema.name.replace('_', ' '))
        put("parameters", buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                schema.params.forEach { param ->
                    put(param.name, buildJsonObject {
                        put("type", jsonType(param.type))
                        if (param.type == ToolParamType.STRING_LIST) {
                            put("items", buildJsonObject { put("type", "string") })
                        }
                    })
                }
            })
            put("required", buildJsonArray {
                schema.requiredParams.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.name)) }
            })
        })
    })

    override fun execute(paramsJsonString: String): String =
        "Manual tool calling is enabled; native execution handles ${schema.name}."

    private fun jsonType(type: ToolParamType): String = when (type) {
        ToolParamType.STRING -> "string"
        ToolParamType.INT -> "integer"
        ToolParamType.BOOLEAN -> "boolean"
        ToolParamType.FLOAT, ToolParamType.DOUBLE -> "number"
        ToolParamType.STRING_LIST -> "array"
    }

    private companion object {
        val TOOL_DESCRIPTIONS = mapOf(
            "speak_response" to "Speak briefly or ask for missing information",
            "open_app" to "Open a named installed app",
            "send_whatsapp" to "Prepare a WhatsApp draft; never send",
            "draft_email" to "Prepare an email draft; never send",
            "open_calendar" to "Open Calendar without adding an event",
            "open_calendar_insert" to "Open a reviewable new-event form",
            "check_calendar" to "Read today's calendar events",
            "read_screen" to "Read current accessibility text",
            "ocr_screen" to "OCR the current screen",
            "describe_scene" to "Describe screen evidence",
            "prepare_document_fill" to "Open offline PDF or DOCX fill workflow",
            "system_control" to "Perform one visible accessibility action"
        )
    }
}
