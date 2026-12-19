package ru.fuugft.hhauto.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HhParserTest {
    private fun res(name: String) = javaClass.classLoader.getResource(name)!!.readText()

    @Test
    fun parsesSearchState() {
        val page = assertNotNull(HhParser.parseSearch(res("search_state.json"), now = 1797600000))
        assertTrue((page.total ?: 0) > 0)
        assertEquals(3, page.vacancies.size)
        val v = page.vacancies[0]
        assertEquals("140631095", v.id)
        assertEquals("Ведита", v.company)
        assertEquals(listOf("REMOTE"), v.workFormats)
        assertEquals("between1And3", v.experience)
        assertEquals(993, v.totalResponses)
        assertEquals(1797517061L, v.publishedAt)
        assertEquals(false, v.userTestPresent)
        assertTrue(page.vacancies.last().userTestPresent, "в фикстуре третья вакансия — с тестом")
    }

    @Test
    fun parsesVacancyPage() {
        val base = HhParser.parseSearch(res("search_state.json"))!!.vacancies[0]
        val v = assertNotNull(HhParser.parseVacancyPage(res("vacancy_state.json"), base))
        assertEquals(base.id, v.id)
        assertTrue(v.keySkills.contains("QA"))
        val d = assertNotNull(v.description)
        assertTrue(d.contains("Vedita"))
        assertTrue(!d.contains("<") && !d.contains("&lt;"))
        assertEquals(992, v.totalResponses)
    }

    @Test
    fun badInputReturnsNull() {
        assertEquals(null, HhParser.parseSearch("not json"))
        assertEquals(null, HhParser.parseVacancyPage("{}"))
    }

    @Test
    fun htmlToText() {
        assertEquals("Привет\n• один\n• два & три", HhParser.htmlToText("&lt;p&gt;Привет&lt;/p&gt;&lt;ul&gt;&lt;li&gt;один&lt;/li&gt;&lt;li&gt;два &amp;amp; три&lt;/li&gt;&lt;/ul&gt;"))
    }
}
