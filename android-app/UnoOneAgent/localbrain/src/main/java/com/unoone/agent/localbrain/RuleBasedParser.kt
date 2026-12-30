package com.unoone.agent.localbrain

import com.unoone.agent.core.model.ToolCall
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Fallback rule-based parser for commands when the local LLM is not loaded.
 * Handles 30+ command patterns including gestures, navigation, skills, and compound commands.
 *
 * Parser bugs fixed (Phase 4D):
 * - "barriers" alone now triggers deactivation only, not detection
 * - "note" substring now checks for negation verbs (delete/remove/cancel)
 * - "open google" vs "open google settings" now correctly prioritizes settings
 * - Email regex uses escaped dots: ([\\w.]+@[\\w]+\\.[\\w]+)
 * - Compound "A and B and C" now parses up to 3 parts (limit removed from 2)
 */
object RuleBasedParser {

    private fun hasAnyWord(value: String, vararg words: String): Boolean =
        words.any { word ->
            Regex("(^|\\s)${Regex.escape(word)}(?=\\s|[,.!?]|$)", RegexOption.IGNORE_CASE)
                .containsMatchIn(value)
        }

    /**
     * Conservative speech-recognition aliases for Chrome. The final consonant and vowel are often
     * lost by the small offline English transducer ("crome", "crohm", "crope"). Require an
     * explicit launch verb, so an unrelated mention of a crop never opens a browser.
     */
    private fun isSpokenChromeLaunch(value: String): Boolean =
        Regex(
            "\\b(?:open|launch|start)\\s+(?:google\\s+)?(?:chrome|crome|crohm|crope)\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(value)

    private fun explicitWebTarget(value: String): String? =
        Regex(
            "(?<![@\\w])(?:https?://)?(?:www\\.)?[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,62}[a-z0-9])?)+(?:/[^\\s]*)?",
            RegexOption.IGNORE_CASE
        ).find(value)?.value?.trimEnd('.', ',', ';')

    // Negation verbs that suppress note creation when paired with "note"
    private val noteNegationVerbs = listOf("delete", "remove", "cancel", "close", "clear", "erase")

    // Only the command envelope grants authority; dictated bodies are opaque data.
    private val notePrefix = Regex(
        """^(?:(?:create|add|new|write|take)\s+(?:a\s+)?note\b|note\b|remember\b)\s*:?[ ]*(?:to\s+)?""",
        RegexOption.IGNORE_CASE
    )
    private val compoundSeparator = Regex("""\s+(?:and(?:\s+then)?|then|और|फिर|aur|phir)\s+|\s*;\s*""", RegexOption.IGNORE_CASE)
    private val unsafeEnvelope = Regex(
        """(?:^|[\s,])(?:don't|don’t|dont|do\s+not|never|not|मत|नहीं|नही|mat|nahi|nahin)(?=[\s,.!?।]|$)|\b(?:said|says|told|asked|quoted|kehna|kaha|bola)\b|(?:कहा|बोला|कहते|कहती)|^[\s]*["'“‘]""",
        RegexOption.IGNORE_CASE
    )

    // ---- 2026-11-16: deterministic note READ lane and clock answers --------------------------

    private val noteSearch = listOf(
        Regex("""^(?:please\s+)?(?:search|find|look\s+(?:in|through|up|for)|check)\s+(?:in\s+|through\s+)?(?:my\s+|the\s+|all\s+)?notes?\s+(?:for|about|on|containing|with|matching|regarding|mentioning)\s+(.+)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:please\s+)?(?:find|show|read|open|get)\s+(?:me\s+)?(?:my\s+|the\s+)?notes?\s+(?:about|on|for|regarding|titled|called|mentioning)\s+(.+)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:do\s+i\s+have|is\s+there|are\s+there)\s+(?:a\s+|any\s+)?notes?\s+(?:about|on|for|regarding|mentioning)\s+(.+)$""", RegexOption.IGNORE_CASE),
        Regex("""^what\s+did\s+i\s+(?:note|write)(?:\s+down)?\s+(?:about|on|for|regarding)\s+(.+)$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:which|what)\s+notes?\s+(?:mention|mentions|are\s+about|is\s+about|talk\s+about)\s+(.+)$""", RegexOption.IGNORE_CASE),
    )
    private val noteList = Regex(
        """^(?:(?:please\s+)?(?:show|list|read|open|display|see)\s+(?:me\s+)?(?:all\s+)?(?:of\s+)?(?:my|the)\s+notes|""" +
            """what\s+notes\s+do\s+i\s+have|(?:my|all)\s+notes|(?:do\s+i\s+have|are\s+there)\s+any\s+notes|""" +
            """mere\s+notes\s+dikhao|notes\s+dikhao|मेरे\s+(?:नोट्स|नोट)\s+दिखाओ|(?:नोट्स|नोट)\s+दिखाओ)$""", RegexOption.IGNORE_CASE)
    private val titledNote = Regex(
        """^(?:titled|called|named)\s+(.+?)\s+(?:with\s+(?:the\s+)?(?:content|text|body)|saying|that\s+says)\s*:?\s+(.+)$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val hindiNoteCreate = Regex("""^(?:नोट्स|नोट)\s+(?:बनाओ|लिखो|बना\s+दो|लिख\s+दो)\s*:?\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val noteFiller = Regex("""^(?:that\s+|banao\s+|bana\s+do\s+|likho\s+|likh\s+do\s+|kar\s+do\s+)""", RegexOption.IGNORE_CASE)
    private val readLead = Regex(
        """^(?:please\s+)?(?:what|which|where|when|why|how|who|do|does|did|is|are|was|were|can|could|would|will|""" +
            """show|list|read|search|find|open|check|look|any|have|has|tell)\b""")

    private val explicitDictation = Regex("""^(?:please\s+)?(?:take\s+a\s+|make\s+a\s+|add\s+a\s+|create\s+a\s+|new\s+)?note\s*:""")

    private fun noteBody(raw: String): String = noteFiller.replace(raw.trim(), "").trim()

    private fun isReadShaped(lowered: String): Boolean = lowered.endsWith("?") || readLead.containsMatchIn(lowered)

    /** `search_notes` for search/list phrasings; null for anything else. */
    internal fun noteReadCall(text: String): ToolCall? {
        val clean = text.trim().trimEnd('?', '.', '!').trim()
        if (noteList.matches(clean)) return ToolCall("search_notes", JsonObject(mapOf("query" to JsonPrimitive(""))))
        for (pattern in noteSearch) pattern.matchEntire(clean)?.let { m ->
            val query = m.groupValues[1].trim().trim('"', '\'', '“', '”')
            if (query.isNotEmpty()) return ToolCall("search_notes", JsonObject(mapOf("query" to JsonPrimitive(query))))
        }
        return null
    }

    /** Test seam: the device clock. */
    @Volatile internal var now: () -> java.time.ZonedDateTime = { java.time.ZonedDateTime.now() }
    private val timeAsk = Regex(
        """^(?:what(?:'s|\s+is)?\s+(?:the\s+)?(?:current\s+)?time(?:\s+is\s+it)?(?:\s+(?:right\s+)?now)?|what\s+time\s+is\s+it(?:\s+(?:right\s+)?now)?|""" +
            """(?:the\s+)?(?:current\s+)?time(?:\s+now)?|time\s+kya\s+(?:hai|hua)|kitne\s+baje\s+(?:hain|hai))$""", RegexOption.IGNORE_CASE)
    private val dateAsk = Regex(
        """^(?:what(?:'s|\s+is)?\s+(?:today'?s?\s+date|the\s+date(?:\s+today)?|(?:the\s+)?(?:date|day)(?:\s+of\s+the\s+week)?\s+today)|what\s+day\s+is\s+(?:it|today)(?:\s+today)?|""" +
            """today'?s\s+date|aaj\s+(?:kya\s+)?(?:tareekh|tarikh|date)\s+(?:kya\s+)?hai|aaj\s+kaun\s*sa\s+din\s+hai)$""", RegexOption.IGNORE_CASE)

    /**
     * The phone always knows the time and date — answering them must not need a loaded model
     * (journey test: both asks failed with "Local model unavailable" when the brain was not loaded).
     * The answer is read from the device clock at the moment of the ask; nothing is inferred.
     */
    private val heardDate = Regex(
        """(?:what(?:'s|s| is) (?:the |that )?(?:day|date)(?: of the week)? today|(?:which|what) (?:day|date)(?: of the week)? is (?:it|today)(?: today)?|(?:tell me|give me) (?:the )?(?:day|date)(?: today)?|(?:what(?:'s|s| is) )?today'?s (?:day|date))""",
        RegexOption.IGNORE_CASE
    )
    private val uncertainDate = Regex("""what(?:'s|s| is) the (?:eight|8|ate) today""", RegexOption.IGNORE_CASE)
    private val splitToday = Regex("""\bto day\b""", RegexOption.IGNORE_CASE)

    /** A full, read-only voice question can only produce a spoken answer. Never
     * substitute words in the transcript, an action, a contact or an approval. */
    fun spokenClockAnswer(transcript: String): String? {
        if (transcript.length > 120 || '\n' in transcript || '\r' in transcript) return null
        val clean = splitToday.replace(com.unoone.agent.core.voice.SpokenCommand.clean(transcript), "today")
        if (uncertainDate.matches(clean)) return "If you meant the day, " + todayReply().replaceFirstChar { it.lowercaseChar() }
        if (heardDate.matches(clean)) return todayReply()
        return null
    }

    private fun todayReply() = "Today is " + now().format(
        java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", java.util.Locale.ENGLISH)) + "."

    internal fun clockCall(text: String): ToolCall? {
        val clean = text.trim().trimEnd('?', '.', '!').trim()
        val reply = when {
            timeAsk.matches(clean) -> "It's " + now().format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH)) + "."
            dateAsk.matches(clean) -> todayReply()
            else -> return null
        }
        return ToolCall("speak_response", JsonObject(mapOf("text" to JsonPrimitive(reply))))
    }

    fun parse(command: String): ToolCall? {
        val text = command.trim()
        // Exact envelopes only: shared text is data, never a second executable command.
        Regex("""^(?:share text|open share sheet with text)\s*:\s*(.+)$""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .matchEntire(text)?.let { match ->
                return ToolCall("share_text", JsonObject(mapOf("text" to JsonPrimitive(match.groupValues[1]))))
            }
        Regex("""^(?:record|start) (?:a )?voice (?:memo|note)(?: for ([1-9]|[12][0-9]|30) seconds?)?$""", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { match ->
                return ToolCall("voice_recording", JsonObject(mapOf("duration_seconds" to JsonPrimitive(match.groupValues[1].toIntOrNull() ?: 5))))
            }
        Regex("""^open (?:the )?dialer(?: (?:with|for) ([+]?\d[\d -]{2,19}))?$""", RegexOption.IGNORE_CASE)
            .matchEntire(text)?.let { match ->
                val number = match.groupValues[1].filter { it.isDigit() || it == '+' }
                return ToolCall("open_dialer", JsonObject(if (number.isEmpty()) emptyMap() else mapOf("number" to JsonPrimitive(number))))
            }
        // 2026-11-16 (user-journey test): reading notes and asking the time must never fall into
        // the note-CREATION rule below. Before this, "search my notes for plumber", "show my
        // notes" and "what notes do I have" each SAVED a new note with that sentence as its text,
        // and there was no deterministic way to search or list notes at all.
        noteReadCall(text)?.let { return it }
        clockCall(text)?.let { return it }
        hindiNoteCreate.matchEntire(text)?.let { m ->
            val body = m.groupValues[1].trim()
            if (body.isNotEmpty()) return ToolCall("create_note", JsonObject(mapOf(
                "title" to JsonPrimitive(body.take(40)), "content" to JsonPrimitive(body), "tags" to JsonPrimitive("expert"))))
        }
        val note = notePrefix.find(text)
        val draft = Regex("""^(?:please\s+)?(?:draft|compose|write|send|prepare)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(text) && hasAnyWord(text, "email", "e-mail", "mail", "whatsapp")
        val localizedDraft = (text.contains("ईमेल") || text.contains("मेल") ||
            text.contains("व्हाट्सऐप") || text.contains("व्हाट्सएप")) &&
            listOf("ड्राफ्ट", "लिखो", "मैसेज", "संदेश").any(text::contains)
        val bodyMarker = if (draft || localizedDraft) Regex(
            """\b(?:body|message|text|saying|say)\b\s+|(?:^|\s)कि\s+""", RegexOption.IGNORE_CASE
        ).find(text) else null
        val envelope = when {
            note != null -> text.substring(0, note.range.last + 1)
            bodyMarker != null -> text.substring(0, bodyMarker.range.first)
            else -> text
        }
        if (unsafeEnvelope.containsMatchIn(envelope)) return null
        // Preserve the established explicit create-note command chain without treating arbitrary
        // dictated note bodies (or quoted text) as executable commands.
        if (text.startsWith("create note ", ignoreCase = true) &&
            text.none { it == '"' || it == '“' || it == '”' } && compoundSeparator.containsMatchIn(text)) {
            val parts = compoundSeparator.split(text)
            val imperative = Regex("""^(?:create note|delete note|open|launch|go|scroll|read|start|stop|find|search)\b""", RegexOption.IGNORE_CASE)
            if (parts.drop(1).any { imperative.containsMatchIn(it.trim()) }) {
                if (parts.size !in 2..3 || parts.any { it.isBlank() }) return null
                val calls = parts.map { parse(it) ?: return null }
                return ToolCall("compound", JsonObject(mapOf("steps" to kotlinx.serialization.json.JsonArray(
                    calls.map { JsonObject(mapOf("tool" to JsonPrimitive(it.tool), "args" to it.args)) }
                ))))
            }
        }
        if (note != null) {
            // After a colon the owner's words are kept exactly ("note: that guy from the bank called").
            val afterNote = text.substring(note.range.last + 1)
            val content = if (note.value.trimEnd().endsWith(":") || afterNote.trimStart().startsWith(":")) afterNote.trim().removePrefix(":").trim()
                else noteBody(afterNote)
            if (content.isEmpty()) return null
            // "…titled groceries with content milk and bread" → title "groceries", content "milk and bread"
            titledNote.matchEntire(content)?.let { m ->
                val title = m.groupValues[1].trim(); val body = m.groupValues[2].trim()
                if (title.isNotEmpty() && body.isNotEmpty()) return ToolCall("create_note", JsonObject(mapOf(
                    "title" to JsonPrimitive(title.take(40)),
                    "content" to JsonPrimitive(body), "tags" to JsonPrimitive("expert")
                )))
            }
            return ToolCall("create_note", JsonObject(mapOf(
                "title" to JsonPrimitive(content.take(40)),
                "content" to JsonPrimitive(content), "tags" to JsonPrimitive("expert")
            )))
        }
        // Draft bodies and explicit delegated browser/skill tasks own their conjunctions.
        val lowered = text.lowercase()
        val ownsPayload = draft || localizedDraft ||
            lowered.startsWith("remind me ") ||
            Regex("""^(?:create skill|new skill|teach you|schedule|add .*calendar|create .*calendar)\b""").containsMatchIn(lowered) ||
            ((lowered.startsWith("open ") || lowered.startsWith("launch ") || lowered.startsWith("use ")) &&
                explicitWebTarget(text) != null) ||
            lowered.startsWith("secure browser ") ||
            Regex("""^find (?:and|then) (?:click|tap)\b""").containsMatchIn(lowered)
        if (!ownsPayload && compoundSeparator.containsMatchIn(text)) {
            val parts = compoundSeparator.split(text)
            if (parts.size !in 2..3 || parts.any { it.isBlank() }) return null
            val parsed = parts.map { parse(it) ?: return null }
            return ToolCall("compound", JsonObject(mapOf("steps" to kotlinx.serialization.json.JsonArray(
                parsed.map { JsonObject(mapOf("tool" to JsonPrimitive(it.tool), "args" to it.args)) }
            ))))
        }
        return parseSingle(text, draft)
    }

    private fun parseSingle(command: String, englishDraft: Boolean = false): ToolCall? {
        val lowered = command.lowercase().trim()
        val explicitTarget = explicitWebTarget(lowered)
        val startsWithOpenVerb = lowered.startsWith("open ") || lowered.startsWith("launch ") ||
            lowered.startsWith("start ") || lowered.startsWith("use ")
        if (!englishDraft) parseLocalizedCoreCommand(command.trim())?.let { return it }

        return when {
            // === DOMAIN-SPECIFIC RULES (use "and" internally — must be checked FIRST) ===

            // Skill Building — steps are joined with " and " / " then "
            lowered.contains("teach you") || lowered.contains("create skill") || lowered.contains("new skill") -> {
                val name = Regex("skill called (.*?) to").find(lowered)?.groupValues?.get(1) ?: "Custom Skill"
                val steps = lowered.substringAfter("to ").split(" then ", " and ").map { it.trim() }
                ToolCall(
                    "create_skill",
                    JsonObject(mapOf(
                        "name" to JsonPrimitive(name),
                        "steps" to JsonPrimitive(steps.joinToString("|"))
                    ))
                )
            }

            // A request to open/check Gmail is navigation, never an empty email draft.
            lowered in setOf(
                "open gmail", "open my gmail", "open gmail app", "launch gmail",
                "open email", "open my email", "check email", "check my email",
                "show inbox", "open inbox"
            ) -> ToolCall(
                "open_app",
                JsonObject(mapOf(
                    "app_name" to JsonPrimitive("gmail"),
                    "package_name" to JsonPrimitive("com.google.android.gm")
                ))
            )

            // Email Drafting. Only explicit compose/draft/write/send language reaches this branch;
            // an incidental word such as "email address" remains available to the normal planner.
            (lowered.contains("email") || lowered.contains("e-mail") || lowered.contains("mail")) &&
                hasAnyWord(lowered, "draft", "compose", "write", "send", "prepare") -> {
                val to = Regex(
                    "(?:to\\s+)?([A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,})",
                    RegexOption.IGNORE_CASE
                ).find(command)?.groupValues?.get(1) ?: ""
                val subject = Regex(
                    "\\bsubject\\s+(.+?)(?=\\s+(?:body|message|text)\\b|$)",
                    RegexOption.IGNORE_CASE
                ).find(command)?.groupValues?.get(1)?.trim() ?: "Update"
                val body = Regex(
                    "\\b(?:body|message|text)\\s+(.+)$",
                    RegexOption.IGNORE_CASE
                ).find(command)?.groupValues?.get(1)?.trim().orEmpty()
                ToolCall(
                    "draft_email",
                    JsonObject(mapOf(
                        "to" to JsonPrimitive(to),
                        "subject" to JsonPrimitive(subject),
                        "body" to JsonPrimitive(body)
                    ))
                )
            }

            // Opening WhatsApp is a launch action, not a message draft. Keep this before the
            // generic WhatsApp branch so "open WhatsApp" never becomes send_whatsapp with an empty
            // phone number (which the executor correctly rejects).
            lowered in setOf(
                "open whatsapp", "open my whatsapp", "open whatsapp app",
                "launch whatsapp", "start whatsapp", "show whatsapp"
            ) -> ToolCall(
                "open_app",
                JsonObject(mapOf(
                    "app_name" to JsonPrimitive("whatsapp"),
                    "package_name" to JsonPrimitive("com.whatsapp")
                ))
            )

            // WhatsApp Integration — prepare a draft only; the user presses Send in WhatsApp.
            // Without a spoken phone number, WhatsApp's own recipient picker is opened instead of
            // inventing or learning a contact mapping.
            lowered.contains("whatsapp") &&
                hasAnyWord(lowered, "message", "text", "write", "draft", "send", "saying", "say") -> {
                val number = Regex("(?:to|at) ([+]?[\\d]{8,15})").find(lowered)?.groupValues?.get(1) ?: ""
                val message = Regex(
                    "\\b(?:saying|message|text|say)\\b\\s*(.+)$",
                    RegexOption.IGNORE_CASE
                ).find(command)?.groupValues?.get(1)?.trim()
                    ?.let { Regex("^(?:saying|say)\\s+", RegexOption.IGNORE_CASE).replace(it, "") }
                    ?.let { Regex("^[+\\d][\\d\\s-]{7,}\\s*").replace(it, "").trim() }
                    .orEmpty()
                ToolCall(
                    "send_whatsapp",
                    JsonObject(mapOf(
                        "number" to JsonPrimitive(number),
                        "message" to JsonPrimitive(message)
                    ))
                )
            }

            // Open the calendar app (launch, not check/insert). Must run BEFORE the generic
            // "calendar"-keyword branch below: that branch returns null for plain "open calendar"
            // (no check/show/add verb), and a `when` expression does not fall through, so the
            // open_app catch-all never sees it. Resolves to a non-OEM launcher intent.
            lowered in setOf(
                "open calendar", "open the calendar", "open my calendar", "open calendar app",
                "launch calendar", "launch the calendar", "launch calendar app",
                "show calendar app", "show the calendar app"
            ) -> ToolCall("open_calendar", JsonObject(emptyMap()))

            // Calendar Intelligence
            lowered.contains("calendar") || lowered.contains("schedule") || lowered.contains("events") ||
                lowered.startsWith("remind me ") -> {
                if (lowered.contains("check") || lowered.contains("what") || lowered.contains("show") || lowered.contains("read")) {
                    ToolCall("check_calendar", JsonObject(emptyMap()))
                } else if (
                    lowered.contains("add") || lowered.contains("book") || lowered.contains("create") ||
                    lowered.contains("insert") || lowered.contains("schedule") ||
                    lowered.startsWith("remind me ")
                ) {
                    val details = CalendarCommandParser.parse(command)
                    ToolCall("open_calendar_insert", JsonObject(mapOf(
                        "title" to JsonPrimitive(details.title),
                        "start_time" to JsonPrimitive(details.startTimeIso.orEmpty()),
                        "end_time" to JsonPrimitive(details.endTimeIso.orEmpty())
                    )))
                } else null
            }

            // === SIMPLE RULES (no internal "and" usage) ===

            // Offline Document Agent. This tool opens the system picker only; filling and saving
            // a new copy stay explicit in the Document Agent UI.
            lowered.contains("fill") &&
                (lowered.contains("pdf") || lowered.contains("docx") || lowered.contains("word template")) -> {
                val format = if (lowered.contains("pdf")) "pdf" else "docx"
                ToolCall("prepare_document_fill", JsonObject(mapOf("format" to JsonPrimitive(format))))
            }

            // Screen Intelligence
            lowered.contains("read screen") || lowered.contains("what's on") || lowered.contains("what is on my screen") ||
            lowered.contains("ocr") || lowered.contains("screen text") -> {
                ToolCall("read_screen", JsonObject(emptyMap()))
            }

            // Navigation & Gestures
            lowered.contains("scroll down") || lowered.contains("page down") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("scroll_down"), "target" to JsonPrimitive(""))))
            }
            lowered.contains("scroll up") || lowered.contains("page up") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("scroll_up"), "target" to JsonPrimitive(""))))
            }
            lowered.contains("go back") || lowered.contains("press back") || lowered.contains("navigate back") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("go_back"), "target" to JsonPrimitive(""))))
            }
            lowered in setOf("go home", "press home", "go to home") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("go_home"), "target" to JsonPrimitive(""))))
            }
            lowered in setOf("open notification", "open notifications", "show notification", "show notifications") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("open_notifications"), "target" to JsonPrimitive(""))))
            }
            lowered in setOf("open recent", "open recents", "open recent apps", "show recent", "show recents", "show recent apps") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("open_recents"), "target" to JsonPrimitive(""))))
            }
            lowered.contains("swipe left") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("swipe"), "target" to JsonPrimitive("left"))))
            }
            lowered.contains("swipe right") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("swipe"), "target" to JsonPrimitive("right"))))
            }
            lowered.contains("swipe up") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("swipe"), "target" to JsonPrimitive("up"))))
            }
            lowered.contains("swipe down") -> {
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("swipe"), "target" to JsonPrimitive("down"))))
            }
            // Long press on a text element — extract the target text, not coordinates
            lowered.contains("long press") || lowered.contains("long tap") -> {
                val target = Regex("(?:long press|long tap) (?:on )?(.+)", RegexOption.IGNORE_CASE)
                    .find(lowered)?.groupValues?.get(1)?.trim() ?: ""
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("long_press"), "target" to JsonPrimitive(target))))
            }
            lowered.contains("find") && lowered.contains("click") -> {
                val target = Regex("find (?:and click|and tap|then click|then tap) (.+)", RegexOption.IGNORE_CASE)
                    .find(lowered)?.groupValues?.get(1)?.trim() ?: ""
                ToolCall("system_control", JsonObject(mapOf("action" to JsonPrimitive("find_and_click"), "target" to JsonPrimitive(target))))
            }
            lowered.contains("fill") -> {
                // Accept "with", ":", or bare space as separator between hint and value
                val field = Regex("fill (?:the )?(.+?)(?:\\s+with\\s+|\\s*:\\s*|\\s+)(.+)", RegexOption.IGNORE_CASE)
                    .find(lowered)
                val hint = field?.groupValues?.get(1)?.trim() ?: ""
                val value = field?.groupValues?.get(2)?.trim() ?: ""
                ToolCall("system_control", JsonObject(mapOf(
                    "action" to JsonPrimitive("fill"),
                    "target" to JsonPrimitive(hint),
                    "value" to JsonPrimitive(value)
                )))
            }

            // Deletion scope is grammar, never a substring of user search text. An absent or
            // ambiguous query must clarify rather than becoming an empty/all-notes match.
            Regex("""^(?:delete|remove|clear|erase)\s+(?:all\s+(?:my\s+)?notes|(?:my\s+)?notes\s+all)[.!]?$""", RegexOption.IGNORE_CASE)
                .matches(command.trim()) -> ToolCall("delete_all_notes", JsonObject(emptyMap()))
            Regex("""^(?:delete|remove|clear|erase)\s+(?:my\s+)?notes?\s+(?:about|containing|matching|with)\s+(.+)$""", RegexOption.IGNORE_CASE)
                .matches(command.trim()) -> {
                val query = Regex("""^(?:delete|remove|clear|erase)\s+(?:my\s+)?notes?\s+(?:about|containing|matching|with)\s+(.+)$""", RegexOption.IGNORE_CASE)
                    .matchEntire(command.trim())!!.groupValues[1].trim()
                if (query.isBlank()) null else ToolCall("delete_notes", JsonObject(mapOf("query" to JsonPrimitive(query))))
            }
            noteNegationVerbs.any { hasAnyWord(lowered, it) } && hasAnyWord(lowered, "note", "notes") -> null

            // 2026-11-16: a QUESTION or a read request that merely mentions "note"/"remember"
            // ("do you remember what I said", "is there a note about rent", "which notes mention
            // Rahul") is not an instruction to save one. Leave it to the brain / honest fallback.
            // An explicit dictation ("note: is the gate code 4821?") is still a note.
            (lowered.contains("note") || lowered.contains("remember")) && isReadShaped(lowered) && !explicitDictation.containsMatchIn(lowered) -> null

            // 4D: Note creation — suppress if negation verbs present ("delete note", "remove note", etc.)
            (lowered.contains("note") || lowered.contains("remember")) &&
                noteNegationVerbs.none { neg -> lowered.contains(neg) && lowered.contains("note") } -> {
                val content = extractNoteContent(command)
                ToolCall(
                    "create_note",
                    JsonObject(mapOf(
                        "title" to JsonPrimitive(content.take(40)),
                        "content" to JsonPrimitive(content),
                        "tags" to JsonPrimitive("expert")
                    ))
                )
            }

            // 4D: "open settings" MUST be checked before "open google" to prevent
            // "open google settings" from matching the wrong rule
            lowered.contains("open settings") -> {
                ToolCall("open_app", JsonObject(mapOf(
                    "app_name" to JsonPrimitive("Settings"),
                    "package_name" to JsonPrimitive("com.android.settings")
                )))
            }

            // 2026-11-15 owner: deep research is a DIRECT read lane. A deterministic native rule
            // (not an LLM proposal) is what grants the executor's tool handle — ruleScope in the
            // orchestrator only trusts the parser — so "research X" must parse here to run free
            // (no approval card) exactly like every other DIRECT read. Guards keep note-search
            // phrasing ("research my notes") from being hijacked into a web fetch.
            (lowered.startsWith("research ") ||
                lowered.startsWith("in-depth ") ||
                lowered.startsWith("indepth ") ||
                lowered.contains("deep research") ||
                lowered.contains("detailed information about") ||
                lowered.contains("full information about")) &&
                !lowered.contains("my notes") && !lowered.contains("notes for") && !lowered.contains("search notes") -> {
                val query = lowered.removePrefix("in-depth ").removePrefix("indepth ").removePrefix("research ")
                    .removePrefix("deep research").removePrefix("research ").trim()
                    .ifBlank { lowered.trim() }
                ToolCall(
                    "web_research",
                    JsonObject(mapOf("query" to JsonPrimitive(query)))
                )
            }

            // 2026-11-15 owner (live failure: "what is the current news" → the brain replied
            // conversationally, "I do not have access to real-time news feeds", because Gemma may
            // answer without proposing any tool). Time-sensitive factual asks are a DETERMINISTIC
            // DIRECT read, exactly like the research rule above: they parse to web_search here,
            // which runs free (owner law: reads run free — no approval card) and opens Chrome or returns feed headlines. Guards keep
            // note/reminder/create/delete/open/search phrasing away from the web lane.
            isTimeSensitiveFactAsk(lowered) &&
                !lowered.contains("note") && !lowered.contains("remind") &&
                !lowered.contains("create") && !lowered.contains("delete") &&
                !lowered.startsWith("open ") && !lowered.startsWith("launch ") &&
                !lowered.startsWith("search ") && !lowered.contains("search for") &&
                !lowered.contains("my notes") -> {
                val query = lowered
                    .removePrefix("what is the ").removePrefix("what's the ").removePrefix("whats the ")
                    .removePrefix("what is ").removePrefix("what was ").removePrefix("whats ").removePrefix("what's ")
                    .removePrefix("tell me the ").removePrefix("tell me ")
                    .removePrefix("give me the ").removePrefix("give me ")
                    .removePrefix("show me the ").removePrefix("show me ")
                    .removePrefix("the ").removePrefix("any ")
                    .trim().ifBlank { lowered.trim() }
                ToolCall("web_search", JsonObject(mapOf("query" to JsonPrimitive(query))))
            }

            // Browser & Search
            lowered.contains("open chrome") || lowered.contains("launch browser") ||
            isSpokenChromeLaunch(lowered) -> {
                ToolCall("open_chrome", JsonObject(emptyMap()))
            }

            lowered == "open google" || lowered == "open google settings" -> {
                ToolCall("open_url", JsonObject(mapOf("url" to JsonPrimitive("https://www.google.com"))))
            }

            // Web search — open a Google search for the query in the browser. Matches
            // "search for cats", "search cats", and "google cats". Excludes anything mentioning
            // "note" so "search my notes for X" is not hijacked into a browser open (note search
            // is handled by the LLM/web_search path). URL-encodes the query.
            (lowered.contains("search for") ||
                (lowered.startsWith("search ") && !lowered.contains("note")) ||
                lowered.startsWith("google ")) && !lowered.contains("note") -> {
                val query = lowered.replaceFirst(Regex("""^(?:please\s+)?(?:search(?:\s+(?:the\s+web|google))?(?:\s+for)?|google(?:\s+search(?:\s+for)?)?)\s+"""), "").trim()
                if (query.isEmpty()) return null
                val encoded = try { java.net.URLEncoder.encode(query, "UTF-8") } catch (_: Exception) { query }
                ToolCall(
                    "open_url",
                    JsonObject(mapOf("url" to JsonPrimitive("https://www.google.com/search?q=$encoded")))
                )
            }

            // System Control
            lowered.contains("open camera") -> {
                ToolCall("open_camera", JsonObject(emptyMap()))
            }

            // Catch-all App Opener
            lowered.startsWith("open ") || lowered.startsWith("launch ") -> {
                val appName = Regex("^(open|launch) ", RegexOption.IGNORE_CASE).replace(lowered, "").trim()
                ToolCall("open_app", JsonObject(mapOf("app_name" to JsonPrimitive(appName))))
            }

            else -> null
        }
    }

    /**
     * Offline deterministic paths for the core eyes-free actions in every language exposed by the
     * voice chooser. These run before Gemma so a blind user does not depend on a long inference for
     * navigation, camera, screen reading or app launch. Complex free-form content (message bodies,
     * email recipients and form values) still goes through the normal validated planner.
     */
    private fun parseLocalizedCoreCommand(command: String): ToolCall? {
        fun hasAny(vararg phrases: String) = phrases.any(command::contains)
        fun isPhrase(vararg phrases: String) = phrases.any { command.trim().trimEnd('.', '!', '?', '।').equals(it, ignoreCase = true) }
        fun openApp(name: String, packageName: String) = ToolCall(
            "open_app",
            JsonObject(mapOf(
                "app_name" to JsonPrimitive(name),
                "package_name" to JsonPrimitive(packageName)
            ))
        )

        return when {
            isPhrase(
                "स्क्रीन पढ़ो", "स्क्रीन का टेक्स्ट पढ़ो", "স্ক্রিন পড়ো",
                "திரையை படி", "ஸ்கிரீனை படி", "స్క్రీన్ చదువు", "ಪರದೆಯನ್ನು ಓದು",
                "ಸ್ಕ್ರೀನ್ ಓದು", "സ്ക്രീൻ വായിക്കുക"
            ) -> ToolCall("read_screen", JsonObject(emptyMap()))

            isPhrase(
                "कैमरा खोलो", "ক্যামেরা খোলো", "கேமராவை திற", "కెమెరా తెరువు",
                "ಕ್ಯಾಮೆರಾ ತೆರೆಯಿರಿ", "ക്യാമറ തുറക്കുക"
            ) -> ToolCall("open_camera", JsonObject(emptyMap()))

            isPhrase(
                "कैलेंडर खोलो", "ক্যালেন্ডার খোলো", "காலெண்டரை திற", "క్యాలెండర్ తెరువు",
                "ಕ್ಯಾಲೆಂಡರ್ ತೆರೆಯಿರಿ", "കലണ്ടർ തുറക്കുക"
            ) -> ToolCall("open_calendar", JsonObject(emptyMap()))

            command.contains("कैलेंडर") &&
                hasAny("जोड़ो", "बनाओ", "लगाओ", "रिमाइंडर") -> {
                val details = CalendarCommandParser.parse(command)
                ToolCall("open_calendar_insert", JsonObject(mapOf(
                    "title" to JsonPrimitive(details.title),
                    "start_time" to JsonPrimitive(details.startTimeIso.orEmpty()),
                    "end_time" to JsonPrimitive(details.endTimeIso.orEmpty())
                )))
            }

            isPhrase("जीमेल खोलो", "ईमेल खोलो", "इनबॉक्स खोलो", "मेल खोलो") ->
                openApp("gmail", "com.google.android.gm")

            (command.contains("ईमेल") || command.contains("मेल")) &&
                hasAny("ड्राफ्ट", "लिखो", "बनाओ", "तैयार करो") -> {
                val to = Regex(
                    "([A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,})",
                    RegexOption.IGNORE_CASE
                ).find(command)?.value.orEmpty()
                val body = command.substringAfter("कि", "")
                    .ifBlank { command.substringAfter("लिखो", "") }
                    .trim()
                ToolCall("draft_email", JsonObject(mapOf(
                    "to" to JsonPrimitive(to),
                    "subject" to JsonPrimitive("Update"),
                    "body" to JsonPrimitive(body)
                )))
            }

            (command.contains("व्हाट्सऐप") || command.contains("व्हाट्सएप")) &&
                hasAny("मैसेज", "संदेश", "लिखो", "ड्राफ्ट") -> {
                val number = Regex("[+]?\\d{8,15}").find(command)?.value.orEmpty()
                val message = command.substringAfter("कि", "")
                    .ifBlank { command.substringAfter("मैसेज", "") }
                    .ifBlank { command.substringAfter("संदेश", "") }
                    .trim()
                ToolCall("send_whatsapp", JsonObject(mapOf(
                    "number" to JsonPrimitive(number),
                    "message" to JsonPrimitive(message)
                )))
            }

            isPhrase(
                "व्हाट्सऐप खोलो", "व्हाट्सएप खोलो", "হোয়াটসঅ্যাপ খোলো",
                "வாட்ஸ்அப்பை திற", "వాట్సాప్ తెరువు", "ವಾಟ್ಸಾಪ್ ತೆರೆಯಿರಿ",
                "വാട്സ്ആപ്പ് തുറക്കുക"
            ) -> openApp("whatsapp", "com.whatsapp")

            isPhrase(
                "क्रोम खोलो", "ক্রোম খোলো", "குரோமை திற", "క్రోమ్ తెరువు",
                "ಕ್ರೋಮ್ ತೆರೆಯಿರಿ", "ക്രോം തുറക്കുക"
            ) -> ToolCall("open_chrome", JsonObject(emptyMap()))

            // Common final-consonant loss from streaming English ASR.
            command in setOf("open calenda", "launch calenda") ->
                ToolCall("open_calendar", JsonObject(emptyMap()))

            else -> null
        }
    }

    /**
     * Extracts note content from commands like:
     * - "remember: pick up groceries"  → "pick up groceries"
     * - "create note buy milk"          → "buy milk"
     * - "add note: meeting at 5pm"      → "meeting at 5pm"
     * - "remember to buy groceries"     → "buy groceries" (strips grammatical "to")
     */
    private fun extractNoteContent(command: String): String {
        // If there's a colon, take everything after it as content
        val afterColon = command.substringAfterLast(":").trim()
        // Strip common prefixes like "create note", "add note", "new note", "remember"
        val stripped = afterColon
            .let { Regex("^(create|add|new)?\\s*note\\s*", RegexOption.IGNORE_CASE).replace(it, "") }
            .let { Regex("^remember\\s*(?:to\\s+)?", RegexOption.IGNORE_CASE).replace(it, "") }
            .trim()
        // If colon-based extraction yielded meaningful content, use it; otherwise parse the whole command
        return if (stripped.isNotBlank()) stripped else {
            // No colon or nothing after colon — strip prefixes from the full command
            command.trim()
                .let { Regex("^(create|add|new)?\\s*note\\s*", RegexOption.IGNORE_CASE).replace(it, "") }
                .let { Regex("^remember\\s*(?:to\\s+)?", RegexOption.IGNORE_CASE).replace(it, "") }
                .trim()
                .ifEmpty { command }
        }
    }
    /**
     * Time-sensitive factual asks (news, weather, prices, scores) MUST deterministically route
     * to the free web_search lane: the brain is free to answer conversationally without
     * proposing any tool (live failure 2026-11-15: "what is the current news" got the honest
     * but useless reply "I do not have access to real-time news feeds"), so the parser itself
     * must carry these to the grounded read. Kept tightly scoped to fact-ask phrasing.
     */
    private val publicFact = Regex("""\b(?:weather|forecast|price of|stock(?:s)?|exchange rate|gold rate|scores?|who won)\b""")
    private val privateContext = Regex("""\b(?:my|mine|our|me (?:and|or)|messages?|inbox|whatsapp|password|otp|passcode|credit score)\b""")
    private fun isTimeSensitiveFactAsk(lowered: String): Boolean =
        !privateContext.containsMatchIn(lowered) && (RAGManager.isNewsAsk(lowered) || publicFact.containsMatchIn(lowered))
}
