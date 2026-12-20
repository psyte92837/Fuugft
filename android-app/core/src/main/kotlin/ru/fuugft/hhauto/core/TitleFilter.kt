package ru.fuugft.hhauto.core

/**
 * Фильтр вакансий по названию.
 * include — слова через запятую: вакансия остаётся, если в названии есть хотя бы одно (пусто — все).
 * exclude — слова через запятую: вакансия убирается, если в названии есть любое.
 * Регистр, «ё/е» и латинские буквы-двойники (1C / 1С) не важны.
 */
object TitleFilter {
    private val twins = mapOf(
        'a' to 'а', 'b' to 'в', 'c' to 'с', 'e' to 'е', 'h' to 'н', 'k' to 'к', 'm' to 'м',
        'o' to 'о', 'p' to 'р', 't' to 'т', 'x' to 'х', 'y' to 'у', 'ё' to 'е',
    )

    fun norm(s: String): String = s.lowercase().map { twins[it] ?: it }.joinToString("").replace(Regex("\\s+"), " ").trim()

    fun words(s: String): List<String> = s.split(',', ';', '\n').map { norm(it) }.filter { it.isNotEmpty() }.distinct()

    fun matches(title: String, include: String, exclude: String): Boolean {
        val t = norm(title)
        if (words(exclude).any { t.contains(it) }) return false
        val inc = words(include)
        return inc.isEmpty() || inc.any { t.contains(it) }
    }

    fun isActive(include: String, exclude: String) = words(include).isNotEmpty() || words(exclude).isNotEmpty()
}
