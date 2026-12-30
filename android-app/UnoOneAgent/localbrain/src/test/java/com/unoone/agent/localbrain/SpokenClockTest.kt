package com.unoone.agent.localbrain

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class SpokenClockTest {
    @Test fun clockAnswersSurviveSplitWordsAndSpokenFillers() {
        val original = RuleBasedParser.now
        try {
            RuleBasedParser.now = { ZonedDateTime.parse("2026-12-30T21:10:00+05:30[Asia/Kolkata]") }
            for (q in listOf("What is the day today?", "What day is it to day", "Which day is it?",
                    "WHAT IS THAT DAY TO DAY", "What's the day of the week today?", "Can you tell me the date please")) {
                assertEquals(q, "Today is Wednesday, 30 December 2026.", RuleBasedParser.spokenClockAnswer(q))
            }
            assertNotNull(RuleBasedParser.clockCall("What is the day today?"))
            for (q in listOf("what is the eight today", "what is the 8 to day", "What's the ate today?")) {
                assertEquals(q, "If you meant the day, today is Wednesday, 30 December 2026.",
                    RuleBasedParser.spokenClockAnswer(q))
                assertNull(RuleBasedParser.clockCall(q))
            }
        } finally { RuleBasedParser.now = original }
    }

    @Test fun ambiguityNeverRewritesNumbersOrActions() {
        for (q in listOf("what is eight plus eight", "what is at eight today", "what is the eighth today",
                "remind me in eight minutes", "what is the date of Diwali", "what is on my calendar today",
                "send what is the day today", "what is the day today and then open mail",
                "say \"what is the date today\"", "yes", "cancel", "set an alarm for eight today",
                "what is the eight today in London", "my day today", "call eight today")) {
            assertNull(q, RuleBasedParser.spokenClockAnswer(q))
        }
    }
}
