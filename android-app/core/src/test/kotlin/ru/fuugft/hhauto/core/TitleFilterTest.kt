package ru.fuugft.hhauto.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TitleFilterTest {
    @Test fun includeAnyWord() {
        assertTrue(TitleFilter.matches("Программист 1С", "1с, программист", ""))
        assertTrue(TitleFilter.matches("Разработчик 1C:ERP (латинская C)", "1с", ""))
        assertFalse(TitleFilter.matches("Кладовщик на склад", "1с, программист", ""))
    }

    @Test fun excludeWins() {
        assertFalse(TitleFilter.matches("Ведущий программист 1С (стажёр)", "1с", "стажер"))
        assertFalse(TitleFilter.matches("Консультант 1С", "1с", "консультант; аналитик"))
        assertTrue(TitleFilter.matches("Программист 1С", "1с", "консультант"))
    }

    @Test fun emptyKeepsAll() {
        assertTrue(TitleFilter.matches("Кладовщик", "", ""))
        assertFalse(TitleFilter.isActive(" , ", ""))
    }
}
