package ru.fuugft.hhauto.core

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import ru.fuugft.hhauto.core.llm.GeminiClient
import ru.fuugft.hhauto.core.llm.LlmException
import ru.fuugft.hhauto.core.llm.OpenAiCompatClient
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GeminiClientTest {
    private lateinit var server: MockWebServer
    @BeforeTest fun up() { server = MockWebServer(); server.start() }
    @AfterTest fun down() { server.shutdown() }
    private fun client(model: String = "gemini-x-flash") =
        GeminiClient("AIzaTESTKEY123", model, baseUrl = server.url("/").toString().trimEnd('/'))

    @Test fun successJsonMode() = runTest {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"thinking","thought":true},{"text":"{\"score\":77}"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":120,"candidatesTokenCount":9}}"""))
        val r = client().complete("sys", "user", jsonMode = true, jsonSchema = Prompts.SCORE_SCHEMA)
        assertEquals("{\"score\":77}", r.text); assertEquals(120, r.inputTokens); assertEquals(9, r.outputTokens)
        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-x-flash:generateContent", req.path)
        assertEquals("AIzaTESTKEY123", req.getHeader("x-goog-api-key"))
        val body = req.body.readUtf8()
        assertTrue("\"responseMimeType\":\"application/json\"" in body && "responseSchema" in body && "systemInstruction" in body)
        assertTrue("AIza" !in req.path!!)
    }

    @Test fun blankModelUsesDefault() = runTest {
        server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"ok"}]}}]}"""))
        client(model = "").complete("s", "u", false)
        assertEquals("/v1beta/models/${GeminiClient.DEFAULT_MODEL}:generateContent", server.takeRequest().path)
        assertEquals("gemini-3.5-flash-lite", GeminiClient.DEFAULT_MODEL)
    }

    @Test fun blocked() = runTest {
        server.enqueue(MockResponse().setBody("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        val e = assertFailsWith<LlmException> { client().complete("s", "u", false) }
        assertEquals(LlmException.Kind.BLOCKED, e.kind)
    }

    @Test fun errors() = runTest {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}"""))
        assertEquals(LlmException.Kind.INVALID_KEY, assertFailsWith<LlmException> { client().complete("s", "u", false) }.kind)
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"code":400,"message":"User location is not supported for the API use.","status":"FAILED_PRECONDITION"}}"""))
        assertEquals(LlmException.Kind.REGION, assertFailsWith<LlmException> { client().complete("s", "u", false) }.kind)
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"code":429,"message":"quota","status":"RESOURCE_EXHAUSTED","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"17s"}]}}"""))
        val rl = assertFailsWith<LlmException> { client().complete("s", "u", false) }
        assertEquals(LlmException.Kind.RATE_LIMIT, rl.kind); assertEquals(17000L, rl.retryAfterMs)
    }

    @Test fun listAndPickModel() = runTest {
        server.enqueue(MockResponse().setBody("""{"models":[
          {"name":"models/gemini-2.0-flash","supportedGenerationMethods":["generateContent"]},
          {"name":"models/gemini-3.0-flash","supportedGenerationMethods":["generateContent","countTokens"]},
          {"name":"models/gemini-3.5-flash-preview-01","supportedGenerationMethods":["generateContent"]},
          {"name":"models/gemini-3.0-flash-lite","supportedGenerationMethods":["generateContent"]},
          {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]}]}"""))
        val models = client().listModels()
        assertEquals(4, models.size)
        assertEquals("gemini-3.0-flash", GeminiClient.pickDefaultModel(models))
    }

    @Test fun openAiCompat() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"привет"},"finish_reason":"stop"}],"usage":{"prompt_tokens":5,"completion_tokens":2}}"""))
        val c = OpenAiCompatClient(server.url("/v1").toString(), "sk-1", "m")
        assertEquals("привет", c.complete("s", "u", true).text)
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path); assertEquals("Bearer sk-1", req.getHeader("Authorization"))
        assertTrue("json_object" in req.body.readUtf8())
    }
}
