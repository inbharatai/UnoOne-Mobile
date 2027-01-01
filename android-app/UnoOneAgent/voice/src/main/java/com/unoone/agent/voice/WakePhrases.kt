package com.unoone.agent.voice

/**
 * Eyes-free (WS2) wake phrases for the offline keyword spotter. "listen" is the core ask for a blind
 * user; "uno one" is retained for users trained on the original wake word.
 *
 * The native keyword spotter is the low-latency path. [commandAfterWakePhrase] is the independent
 * offline-STT fallback: it makes hands-free activation usable when a device/model combination
 * initializes KWS successfully but does not detect a real spoken phrase reliably.
 */
object WakePhrases {
    val LIST: List<String> = listOf("uno one", "uno", "listen", "listen to me")

    /**
     * BPE-tokenized keyword entries for the English streaming Zipformer model declared in
     * `models_manifest.json`. Sherpa KWS does not accept plain phrases here: passing `uno one`
     * directly makes its native constructor abort because `uno` is not a token in `tokens.txt`.
     * Scores and thresholds are deliberately per phrase because the common word "listen" needs a
     * stricter trigger than the more distinctive "uno one".
     */
    val KWS_ENTRIES: List<String> = listOf(
        "▁UN O ▁ONE :2.0 #0.25 @uno_one",
        // 2026-11-16 (owner bug: "it says Listening but spoken commands never work"). Measured in the
        // build sandbox with this exact model and 16 synthesised voices: the entry above fired for
        // 0 of 16 saying "uno one", because this English model HEARS the phrase as "you know one" /
        // "who no one" — tokens the entry never contains. The heard forms below fired for 13 of 16.
        // (WakePhraseMatcher already knew these as transcript aliases; the keyword spotter did not.)
        // Synthesised speech on a desktop CPU, not a human on the phone — see sandbox-eval/KWS-RESULTS.txt.
        "▁YOU ▁KNOW ▁ONE :2.0 #0.25 @uno_one",
        "▁WHO ▁NO ▁ONE :2.0 #0.25 @uno_one",
        "▁WHO ▁KNOW ▁ONE :2.0 #0.25 @uno_one",
        "▁YOU ▁NO ▁ONE :2.0 #0.25 @uno_one",
        // Uses the already-verified first two tokens of the Uno One entry. A stricter threshold
        // limits false positives; the independent transcript matcher still validates the burst.
        "▁UN O :2.2 #0.38 @uno",
        "▁LI S TEN :1.5 #0.35 @listen",
        "▁LI S TEN ▁TO ▁ME :1.5 #0.25 @listen_to_me"
    )

    /**
     * Prefixes accepted by the independent TinyASR wake fallback. The low-latency native
     * KWS uses its own English model; these native
     * phrases make a complete one-breath wake command work in English and Hindi.
     * Longer phrases must precede their shorter forms.
     */
    /**
     * Returns the command following a leading wake phrase, an empty string when the utterance is
     * only a wake phrase, or null when this is ordinary ambient speech.
     */
    fun commandAfterWakePhrase(transcript: String): String? {
        return WakePhraseMatcher.match(transcript)?.command
    }

    /** Removes only a leading wake phrase while preserving identical words inside the command. */
    fun stripFromCommand(transcript: String): String {
        return commandAfterWakePhrase(transcript) ?: transcript.trim()
    }
}
