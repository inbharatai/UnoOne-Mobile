package com.unoone.agent.research

import org.junit.Assert.*
import org.junit.Test

class PublicBiographyTest {
    private val response = """{"query":{"redirects":[{"from":"Sample Person","to":"Sample Author"}],"pages":[
        {"title":"Sample Author","ns":0,"pageid":17,"extract":"Sample Author was a writer of several short stories."}]}}"""

    @Test fun speechAndTypedNamesUseTheSameTitle() {
        assertEquals("Sample Person", PublicBiography.name("who is sample person?"))
        assertEquals("Sample Person", PublicBiography.name("Who was Sample Person"))
    }

    @Test fun privateOrCompoundQuestionsDoNotBecomeNames() {
        for (input in listOf("Who is my doctor", "Who is calling me?", "Who is the current president?",
            "who is Ada and send mail", "who is Ada | Cat", "who is a@b.test", "Who is John 1234567",
            "who is on my calendar", "who is playing today", "research my email", "who is my friend")) {
            assertNull(input, PublicBiography.name(input))
        }
    }

    @Test fun confirmedRedirectLinksToTheCanonicalPage() {
        val page = requireNotNull(PublicBiography.extract("Sample Person", response))
        assertTrue(page.first.startsWith("Sample Author"))
        assertEquals("https://en.wikipedia.org/?curid=17", page.second)
    }

    @Test fun wrongTitleAndAmbiguousPageAreNotAnswers() {
        assertNull(PublicBiography.extract("Other Person", response))
        assertNull(PublicBiography.extract("Sample Person", response.replace("\"ns\":0", "\"ns\":1")))
        assertNull(PublicBiography.extract("Sample Person", response.replace("\"ns\":0", "\"ns\":0,\"pageprops\":{\"disambiguation\":\"\"}")))
    }
}
