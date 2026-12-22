package ru.fuugft.hhauto.core

/**
 * Обезличивание снимков страниц: токены _xsrf/csrf, e-mail и телефоны заменяются заглушками.
 * Делается «по возможности»: снимок страниц аккаунта всё равно может содержать личные данные.
 */
object Redact {
    private val token = Regex("""(?i)((?:_xsrf|xsrf[_-]?token|csrf[_-]?token|xsrftoken|xsrf)(?:&quot;|["'])?\s*(?::|=)\s*(?:&quot;|["'])?)([A-Za-z0-9._~+/=-]{8,})""")
    private val tokenAttr = Regex("""(?i)(name=["']_xsrf["'][^>]*value=["'])([^"']+)""")
    private val email = Regex("""(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}""")
    private val phone = Regex("""(?<![\d\w])\+?[78][\s(\-]*\d{3}[\s)\-]*\d{3}[\s\-]*\d{2}[\s\-]*\d{2}(?!\d)""")
    private val keepEmails = setOf("hh.ru", "headhunter.ru", "example.com")

    fun text(s: String): String {
        var r = token.replace(s) { it.groupValues[1] + "REDACTED" }
        r = tokenAttr.replace(r) { it.groupValues[1] + "REDACTED" }
        r = email.replace(r) { m -> if (keepEmails.any { m.value.lowercase().endsWith("@$it") || m.value.lowercase().endsWith(".$it") }) m.value else "email@redacted" }
        r = phone.replace(r, "+7XXXXXXXXXX")
        return r
    }
}
