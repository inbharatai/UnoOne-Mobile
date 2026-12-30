package com.unoone.agent.voice

/** Suggestions for the manual microphone only. Nothing here can dispatch an action. */
data class SpeechReview(val heard: String, val suggestion: String?)

object VoiceVocabulary {
    val locales = linkedMapOf(
        "" to "UnoOne offline",
        "en-IN" to "English · India", "en-US" to "English · US", "en-GB" to "English · UK",
        "en-AU" to "English · Australia", "en-CA" to "English · Canada",
        "en-SG" to "English · Singapore", "en-ZA" to "English · South Africa"
    )
    val apps = listOf("Gmail", "Google Maps", "Google Drive", "Google Meet", "Google Photos",
        "WhatsApp", "YouTube", "YouTube Music", "Calendar", "Calculator", "Camera",
        "Chrome", "Clock", "Contacts", "Messages", "Settings", "Telegram", "Spotify", "LinkedIn",
        "Instagram", "Facebook", "Outlook", "Notion", "Zoom", "UnoOne")
    val people = listOf("Mahatma Gandhi", "Indira Gandhi", "Rajiv Gandhi", "Rahul Gandhi",
        "Jawaharlal Nehru", "Rabindranath Tagore", "Swami Vivekananda", "Sardar Patel",
        "B R Ambedkar", "Subhas Chandra Bose", "Bhagat Singh", "Sarojini Naidu", "Savitribai Phule",
        "A P J Abdul Kalam", "Srinivasa Ramanujan", "C V Raman", "Kalpana Chawla", "Ratan Tata",
        "Sachin Tendulkar", "Virat Kohli", "Nelson Mandela", "Albert Einstein", "Isaac Newton",
        "Ada Lovelace", "Marie Curie", "Leonardo da Vinci", "William Shakespeare", "Martin Luther King")
    private val question = Regex("""^(who is|who was|tell me about) ([a-z ]+)$""")
    private val launch = Regex("""^(?:open|launch|start|opened) (?:the )?([a-z ]+)$""")
    // A common noun can also be a mangled app name. Do not guess or dispatch it.
    private val ambiguousLaunch = Regex("""^(?:open|launch|start|opened) (?:the )?(?:female|she male|male)$""", RegexOption.IGNORE_CASE)
    private val letters = Regex("[^a-z]")
    private val bareWord = Regex("[a-z]{9,32}")
    private val unsafe = Regex("""\b(?:and|then|send|delete|remove|call|message|remind|email|pay|password|code|pin|otp|yes|no|approve|confirm|cancel|stop|transfer|install|draft|number|tomorrow|today)\b""")

    // Compare both spelling and consonant patterns. A tied match is never a suggestion.
    private fun spelling(s: String) = s.lowercase().replace(letters, "")
    private fun sounds(s: String) = buildString {
        for (letter in s) {
            val c = when (letter) {
                in "aeioux" -> continue
                in "dt" -> 't'
                in "bp" -> 'p'
                in "gj" -> 'j'
                in "fvwh" -> 'v'
                in "ckq" -> 'k'
                in "sz" -> 's'
                else -> letter
            }
            if (lastOrNull() != c) append(c)
        }
    }

    private fun edits(a: String, b: String): Int {
        val row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            var prev = row[0]
            row[0] = i + 1
            for (j in b.indices) {
                val old = row[j + 1]
                row[j + 1] = minOf(old + 1, row[j] + 1, prev + if (a[i] == b[j]) 0 else 1)
                prev = old
            }
        }
        return row.last()
    }

    private fun nearest(raw: String, choices: List<String>, person: Boolean, questionContext: Boolean = false): String? {
        // Ordinary mail requests are ambiguous, and a correctly spelled family name
        // with a different given name is insufficient reason to redirect a question.
        if (!person && (raw.startsWith("my ") || raw in setOf("mail", "male", "e mail"))) return null
        if (person && choices.any {
                it.startsWith("$raw ", ignoreCase = true) || raw.endsWith(" " + it.substringAfterLast(' ').lowercase())
            }) return null
        val original = spelling(raw)
        val term = if (!person && original.length >= 6 && original.endsWith("male"))
            original.dropLast(4) + "mail" else original
        if (term.length !in 4..36 || choices.any { it.equals(raw, true) }) return null
        val key = sounds(term)
        if (key.length < 2) return null
        val ranked = choices.mapNotNull { label ->
            val word = spelling(label)
            if (person && (word.first() != term.first() || term.length < 8)) return@mapNotNull null
            val pattern = sounds(word)
            val phonetic = edits(key, pattern)
            val literal = edits(term, word)
            val scale = maxOf(term.length, word.length)
            // Allow one extra missing consonant in long, explicitly requested names.
            // Keep clipped words and app launches on the stricter threshold.
            val longName = person && questionContext && word.length >= 12 && term.length >= 9 &&
                word.take(2) == term.take(2) && literal <= word.length / 2 && phonetic <= 3
            if (!longName && literal > scale / 3 && (phonetic > (if (person) 2 else 1) ||
                    (phonetic != 0 && literal > (scale * 0.62).toInt()))) return@mapNotNull null
            label to (literal + 2 * phonetic)
        }.sortedBy { it.second }
        val first = ranked.firstOrNull() ?: return null
        return first.first.takeIf { ranked.getOrNull(1)?.second != first.second }
    }

    fun suggest(heard: String): String? {
        if (heard.length > 64) return null
        val text = heard.trim().trimEnd('?', '.', '!').lowercase().replace(Regex("\\s+"), " ")
        if (unsafe.containsMatchIn(text) || ambiguousLaunch.matches(text)) return null
        question.matchEntire(text)?.let { match ->
            val (prefix, target) = match.destructured
            return nearest(target, people, true, questionContext = true)?.let { prefix.replaceFirstChar(Char::uppercase) + " " + it + "?" }
        }
        launch.matchEntire(text.replace("'", "").replace("’", ""))?.let { match ->
            return nearest(match.groupValues[1], apps, false)?.let { "Open " + it }
        }
        // A clipped name alone is ambiguous. Offer an editable question, never infer an action.
        if (bareWord.matches(text)) return nearest(text, people, true)?.let { "Who is " + it + "?" }
        return null
    }

    fun review(heard: String, always: Boolean, english: Boolean): SpeechReview? {
        if (heard.isBlank() || VoiceControlPolicy.isStop(heard)) return null
        val suggestion = if (english) suggest(heard) else null
        val ambiguous = english && heard.length <= 64 && ambiguousLaunch.matches(
            heard.trim().trimEnd('?', '.', '!').replace(Regex("\\s+"), " ")
        )
        return if (always || ambiguous || suggestion != null) SpeechReview(heard, suggestion) else null
    }
}
