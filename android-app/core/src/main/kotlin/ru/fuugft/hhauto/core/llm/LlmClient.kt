package ru.fuugft.hhauto.core.llm

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class LlmResult(
    val text: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val finishReason: String? = null,
)

/** Ошибка провайдера с понятным пользователю текстом. retryable — имеет смысл повторить. */
class LlmException(
    val kind: Kind,
    message: String,
    val retryAfterMs: Long? = null,
) : Exception(message) {
    enum class Kind { INVALID_KEY, NO_ACCESS, REGION, RATE_LIMIT, BLOCKED, SERVER, BAD_REQUEST, NETWORK }
    val retryable get() = kind == Kind.RATE_LIMIT || kind == Kind.SERVER || kind == Kind.NETWORK
}

interface LlmClient {
    suspend fun complete(system: String, user: String, jsonMode: Boolean, jsonSchema: String? = null): LlmResult

    /** Проверка ключа: список доступных моделей. */
    suspend fun listModels(): List<String>
}

@Serializable
enum class ProviderType { GEMINI, OPENAI_COMPAT }

@Serializable
data class LlmSettings(
    val provider: ProviderType = ProviderType.GEMINI,
    /** Для GEMINI пусто = модель по умолчанию (GeminiClient.DEFAULT_MODEL). */
    val model: String = GeminiClient.DEFAULT_MODEL,
    val baseUrl: String = "https://api.openai.com/v1",
    val temperature: Double = 0.3,
    val requestsPerMinute: Int = 10,
    val dailyTokenBudget: Int = 2_000_000,
)

object LlmFactory {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun create(s: LlmSettings, apiKey: String, client: OkHttpClient = http): LlmClient = when (s.provider) {
        ProviderType.GEMINI -> GeminiClient(apiKey, s.model, s.temperature, client)
        ProviderType.OPENAI_COMPAT -> OpenAiCompatClient(s.baseUrl, apiKey, s.model, s.temperature, client)
    }
}

/** До 3 повторов с backoff для временных ошибок. */
suspend fun <T> withRetry(times: Int = 3, block: suspend () -> T): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: LlmException) {
            attempt++
            if (!e.retryable || attempt >= times) throw e
            delay(e.retryAfterMs ?: (1000L shl attempt))
        }
    }
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(LlmException(LlmException.Kind.NETWORK, "Сеть: ${e.message}"))
        }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

fun maskKey(k: String) = if (k.length <= 8) "***" else k.take(4) + "…" + k.takeLast(4)

private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

internal fun Request.Builder.jsonPost(url: String, body: String): Request.Builder =
    url(url).post(body.toRequestBody(JSON_TYPE))
