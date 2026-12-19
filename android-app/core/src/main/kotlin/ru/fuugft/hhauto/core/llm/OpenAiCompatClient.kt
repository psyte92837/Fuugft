package ru.fuugft.hhauto.core.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * OpenAI-совместимый Chat Completions: OpenAI, DeepSeek, OpenRouter, Ollama/LM Studio,
 * а также OpenAI-совместимый эндпоинт Gemini (https://generativelanguage.googleapis.com/v1beta/openai).
 */
class OpenAiCompatClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val temperature: Double = 0.3,
    private val http: OkHttpClient = LlmFactory.http,
) : LlmClient {
    private val base = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun complete(system: String, user: String, jsonMode: Boolean, jsonSchema: String?): LlmResult {
        if (model.isBlank()) throw LlmException(LlmException.Kind.BAD_REQUEST, "Не указана модель")
        val body = buildJsonObject {
            put("model", model)
            put("temperature", temperature)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject { put("role", "user"); put("content", user) }
            }
            if (jsonMode) putJsonObject("response_format") { put("type", "json_object") }
        }
        val rb = Request.Builder().jsonPost("$base/chat/completions", body.toString())
        if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer $apiKey")
        val resp = http.newCall(rb.build()).await()
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw mapError(resp.code, text, resp.header("retry-after"))
        val root = json.parseToJsonElement(text) as JsonObject
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        val content = ((choice?.get("message") as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull
        if (content.isNullOrBlank()) throw LlmException(LlmException.Kind.BLOCKED, "Модель вернула пустой ответ")
        val usage = root["usage"] as? JsonObject
        return LlmResult(
            text = content,
            inputTokens = (usage?.get("prompt_tokens") as? JsonPrimitive)?.intOrNull ?: 0,
            outputTokens = (usage?.get("completion_tokens") as? JsonPrimitive)?.intOrNull ?: 0,
            finishReason = (choice?.get("finish_reason") as? JsonPrimitive)?.contentOrNull,
        )
    }

    override suspend fun listModels(): List<String> {
        val rb = Request.Builder().url("$base/models").get()
        if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer $apiKey")
        val resp = http.newCall(rb.build()).await()
        val text = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) throw mapError(resp.code, text, null)
        val root = json.parseToJsonElement(text) as JsonObject
        return (root["data"] as? JsonArray).orEmpty().mapNotNull {
            ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull
        }
    }

    private fun mapError(code: Int, body: String, retryAfter: String?): LlmException = when {
        code == 401 -> LlmException(LlmException.Kind.INVALID_KEY, "Неверный ключ API")
        code == 403 -> LlmException(LlmException.Kind.NO_ACCESS, "Нет доступа: ${body.take(200)}")
        code == 429 -> LlmException(LlmException.Kind.RATE_LIMIT, "Лимит запросов", retryAfter?.toLongOrNull()?.times(1000))
        code >= 500 -> LlmException(LlmException.Kind.SERVER, "Ошибка сервера ($code)")
        else -> LlmException(LlmException.Kind.BAD_REQUEST, "HTTP $code: ${body.take(300)}")
    }
}
