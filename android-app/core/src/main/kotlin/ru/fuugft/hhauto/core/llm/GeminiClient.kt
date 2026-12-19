package ru.fuugft.hhauto.core.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Нативный Gemini API (Google AI Studio key).
 * POST {base}/v1beta/models/{model}:generateContent, ключ — в заголовке x-goog-api-key (не в URL).
 */
class GeminiClient(
    private val apiKey: String,
    private var model: String,
    private val temperature: Double = 0.3,
    private val http: OkHttpClient = LlmFactory.http,
    private val baseUrl: String = "https://generativelanguage.googleapis.com",
) : LlmClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun complete(system: String, user: String, jsonMode: Boolean, jsonSchema: String?): LlmResult {
        if (apiKey.isBlank()) throw LlmException(LlmException.Kind.INVALID_KEY, "Не задан ключ Gemini")
        if (model.isBlank()) model = DEFAULT_MODEL
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", user) } }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", temperature)
                put("maxOutputTokens", 4096)
                if (jsonMode) {
                    put("responseMimeType", "application/json")
                    jsonSchema?.let { put("responseSchema", json.parseToJsonElement(it)) }
                }
            }
        }
        val req = Request.Builder()
            .jsonPost("$baseUrl/v1beta/models/${model.removePrefix("models/")}:generateContent", body.toString())
            .header("x-goog-api-key", apiKey)
            .build()
        val resp = http.newCall(req).await()
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw mapError(resp.code, text)
        return parseResponse(text)
    }

    internal fun parseResponse(text: String): LlmResult {
        val root = json.parseToJsonElement(text) as JsonObject
        val cand = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
        val finish = (cand?.get("finishReason") as? JsonPrimitive)?.contentOrNull
        val parts = ((cand?.get("content") as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
        val out = parts.mapNotNull { p ->
            val o = p as? JsonObject ?: return@mapNotNull null
            if ((o["thought"] as? JsonPrimitive)?.booleanOrNull == true) null
            else (o["text"] as? JsonPrimitive)?.contentOrNull
        }.joinToString("")
        val usage = root["usageMetadata"] as? JsonObject
        if (out.isBlank()) {
            val block = ((root["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull
            throw LlmException(
                LlmException.Kind.BLOCKED,
                "Gemini не вернул ответ: " + (block?.let { "запрос заблокирован ($it)" } ?: "finishReason=$finish"),
            )
        }
        return LlmResult(
            text = out,
            inputTokens = (usage?.get("promptTokenCount") as? JsonPrimitive)?.intOrNull ?: 0,
            outputTokens = (usage?.get("candidatesTokenCount") as? JsonPrimitive)?.intOrNull ?: 0,
            finishReason = finish,
        )
    }

    override suspend fun listModels(): List<String> {
        if (apiKey.isBlank()) throw LlmException(LlmException.Kind.INVALID_KEY, "Не задан ключ Gemini")
        val req = Request.Builder().url("$baseUrl/v1beta/models?pageSize=200").header("x-goog-api-key", apiKey).get().build()
        val resp = http.newCall(req).await()
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw mapError(resp.code, text)
        val root = json.parseToJsonElement(text) as JsonObject
        return (root["models"] as? JsonArray).orEmpty().mapNotNull { m ->
            val o = m as? JsonObject ?: return@mapNotNull null
            val methods = (o["supportedGenerationMethods"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if ("generateContent" !in methods) null
            else (o["name"] as? JsonPrimitive)?.contentOrNull?.removePrefix("models/")
        }
    }

    companion object {
        /** Модель по умолчанию. Другую можно выбрать в настройках из списка listModels(). */
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

        /** Самая новая стабильная flash-модель (без preview/exp/tts/image/lite), иначе первая доступная. */
        fun pickDefaultModel(models: List<String>): String {
            if (models.isEmpty()) throw LlmException(LlmException.Kind.NO_ACCESS, "Для ключа нет доступных моделей Gemini")
            val stable = models.filter { m ->
                m.startsWith("gemini-") && "flash" in m &&
                    listOf("preview", "exp", "tts", "image", "lite", "live", "audio", "thinking", "embedding").none { it in m }
            }
            fun ver(m: String) = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(m)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            return stable.maxWithOrNull(compareBy<String>({ ver(it) }, { -it.length }))
                ?: models.firstOrNull { it.startsWith("gemini-") } ?: models.first()
        }

        internal fun mapError(code: Int, body: String): LlmException {
            val err = runCatching {
                (Json.parseToJsonElement(body) as JsonObject)["error"] as? JsonObject
            }.getOrNull()
            val status = (err?.get("status") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val msg = (err?.get("message") as? JsonPrimitive)?.contentOrNull ?: body.take(300)
            val details = err?.get("details")?.toString().orEmpty()
            return when {
                "API_KEY_INVALID" in details || "API key not valid" in msg ->
                    LlmException(LlmException.Kind.INVALID_KEY, "Неверный ключ Gemini")
                "location is not supported" in msg.lowercase() ->
                    LlmException(
                        LlmException.Kind.REGION,
                        "Gemini API недоступен в вашем регионе (User location is not supported). " +
                            "Можно выбрать модели Gemini через OpenAI-совместимый пресет (например, OpenRouter).",
                    )
                code == 403 || status == "PERMISSION_DENIED" ->
                    LlmException(LlmException.Kind.NO_ACCESS, "Ключ не имеет доступа к Gemini API: $msg")
                code == 429 || status == "RESOURCE_EXHAUSTED" -> {
                    val delay = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+(?:\\.\\d+)?)s\"").find(details)
                        ?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).toLong() }
                    LlmException(LlmException.Kind.RATE_LIMIT, "Лимит запросов Gemini: $msg", delay)
                }
                code == 404 || status == "NOT_FOUND" ->
                    LlmException(LlmException.Kind.BAD_REQUEST, "Модель Gemini не найдена: $msg. Выберите модель из списка в настройках.")
                code >= 500 -> LlmException(LlmException.Kind.SERVER, "Ошибка сервера Gemini ($code)")
                else -> LlmException(LlmException.Kind.BAD_REQUEST, "Gemini $code: $msg")
            }
        }
    }
}
