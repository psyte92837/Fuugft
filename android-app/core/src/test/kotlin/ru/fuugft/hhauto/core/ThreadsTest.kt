package ru.fuugft.hhauto.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThreadsTest {
    private val now = 1_800_000_000L
    private fun p(id: String, text: String = "Ищем программиста 1С", at: Long = now - 3600) = ThreadsPost(id, "user$id", "https://www.threads.com/@user$id/post/$id", text, at, "q")

    @Test fun queriesAndUrl() {
        assertEquals(listOf("вакансия 1С", "ищем"), ThreadsLogic.queries(ThreadsSettings(queries = "вакансия 1С,\nищем, ищем")))
        val u = ThreadsLogic.searchUrl("вакансия 1С", true)
        assertTrue(u.startsWith("https://www.threads.com/search?q=") && u.endsWith("&filter=recent"), u)
    }

    @Test fun cleanText() {
        val raw = "user1\n2 ч\nИщем программиста 1С\nудалённо\nTranslate\n12\n3\nНравится"
        assertEquals("Ищем программиста 1С\nудалённо", ThreadsLogic.cleanText(raw, "user1"))
    }

    @Test fun filterAndMerge() {
        val s = ThreadsSettings(include = "1с", exclude = "курс", maxAgeDays = 7)
        assertTrue(ThreadsLogic.matches(p("a"), s, now))
        assertTrue(!ThreadsLogic.matches(p("b", "Курс по 1C"), s, now))
        assertTrue(!ThreadsLogic.matches(p("c", at = now - 10 * 86400), s, now))
        val (d1, n1) = ThreadsLogic.merge(ThreadsData(), listOf(p("a"), p("b")), now)
        assertEquals(2, n1)
        val (d2, n2) = ThreadsLogic.merge(d1.copy(hidden = setOf("c")), listOf(p("a"), p("c"), p("d")), now + 60)
        assertEquals(1, n2)
        assertEquals(setOf("a", "b", "d"), d2.posts.map { it.id }.toSet())
        assertTrue(ThreadsLogic.csv(d2.posts).contains("@usera") && ThreadsLogic.html(d2.posts, "T").contains("threads.com/@usera"))
    }
}
