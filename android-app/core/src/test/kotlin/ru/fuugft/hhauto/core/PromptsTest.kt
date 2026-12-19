package ru.fuugft.hhauto.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PromptsTest {
    @Test fun parsesWrappedJson() {
        val e = assertNotNull(Prompts.parseEvaluation(
            "```json\n{\"score\": 82, \"verdict\": \"apply\", \"matched_skills\": [\"Kotlin\"], \"missing_skills\": [], \"red_flags\": [], \"reason\": \"ok\"}\n```",
            "1", "r", 0))
        assertEquals(82, e.score); assertEquals("apply", e.verdict); assertEquals(listOf("Kotlin"), e.matchedSkills)
    }
    @Test fun derivesVerdictAndClamps() {
        val e = assertNotNull(Prompts.parseEvaluation("{\"score\": \"130\"}", "1", "r", 0))
        assertEquals(100, e.score); assertEquals("apply", e.verdict)
    }
    @Test fun brokenJson() {
        assertNull(Prompts.parseEvaluation("score: 80", "1", "r", 0))
        assertNull(Prompts.parseEvaluation("{\"verdict\":\"apply\"}", "1", "r", 0))
    }
    @Test fun outcome() {
        val o = ApplyOutcome.parse("{\"status\":\"SKIPPED_TEST\",\"detail\":\"task-question\"}")
        assertEquals(ApplyStatus.SKIPPED_TEST, o.toStatus())
        assertEquals("UNKNOWN", ApplyOutcome.parse("oops").status)
    }
}
