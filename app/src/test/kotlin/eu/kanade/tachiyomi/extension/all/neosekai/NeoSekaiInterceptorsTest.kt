package eu.kanade.tachiyomi.extension.all.neosekai

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class NeoSekaiInterceptorsTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    @Test
    fun `AuthAndHeadersInterceptor injects Bearer token only for configured API host`() {
        var receivedAuth: String? = null
        var receivedLang: String? = null
        server.createContext("/api/v1/works") { ex ->
            receivedAuth = ex.requestHeaders.getFirst("Authorization")
            receivedLang = ex.requestHeaders.getFirst("Accept-Language")
            val body = """{"code":0,"message":"success","data":{"items":[]}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        val config = NeoSekaiConfig(
            apiBaseUrl = "$baseUrl/api/v1",
            apiToken = "acgp_test_token_123",
        )
        val client = OkHttpClient.Builder()
            .addInterceptor(AuthAndHeadersInterceptor { config })
            .build()

        client.newCall(Request.Builder().url("$baseUrl/api/v1/works").build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals("Bearer acgp_test_token_123", receivedAuth)
        assertTrue(receivedLang?.startsWith("zh-CN") == true)

        // When configured API host differs, Bearer token must NOT be sent
        var leakedAuth: String? = null
        server.createContext("/image/test.jpg") { ex ->
            leakedAuth = ex.requestHeaders.getFirst("Authorization")
            val body = byteArrayOf(1, 2, 3)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        val otherHostClient = OkHttpClient.Builder()
            .addInterceptor(
                AuthAndHeadersInterceptor {
                    NeoSekaiConfig(apiBaseUrl = "https://api.neosek.ai/api/v1", apiToken = "acgp_secret")
                },
            )
            .build()
        otherHostClient.newCall(Request.Builder().url("$baseUrl/image/test.jpg").build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertNull(leakedAuth)
    }

    @Test
    fun `ApiRetryInterceptor retries business 10006 rate limit and succeeds`() {
        val attempts = AtomicInteger(0)
        server.createContext("/api/v1/works") { ex ->
            val n = attempts.incrementAndGet()
            val body = if (n == 1) {
                ex.responseHeaders.add("Retry-After", "1")
                """{"code":10006,"message":"rate limit","data":{"retry_after":1}}"""
            } else {
                """{"code":0,"message":"success","data":{"items":[]}}"""
            }.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        val slept = mutableListOf<Long>()
        val config = NeoSekaiConfig(apiBaseUrl = "$baseUrl/api/v1")
        val client = OkHttpClient.Builder()
            .addInterceptor(
                ApiRetryInterceptor(
                    configProvider = { config },
                    sleeper = { slept += it },
                ),
            )
            .build()

        client.newCall(Request.Builder().url("$baseUrl/api/v1/works").build()).execute().use { resp ->
            assertEquals(200, resp.code)
            assertTrue(resp.body.string().contains("\"code\":0"))
        }
        assertEquals(2, attempts.get())
        assertEquals(listOf(1000L), slept)
    }

    @Test
    fun `ImageFallbackInterceptor switches to fallback mirror then refreshes via POST media urls`() {
        server.createContext("/img/primary.jpg") { ex ->
            ex.sendResponseHeaders(502, -1)
            ex.close()
        }
        server.createContext("/img/fallback1.jpg") { ex ->
            ex.sendResponseHeaders(410, -1)
            ex.close()
        }
        server.createContext("/img/refreshed.jpg") { ex ->
            val data = "OK_IMAGE_BYTES".toByteArray()
            ex.responseHeaders.add("Content-Type", "image/jpeg")
            ex.sendResponseHeaders(200, data.size.toLong())
            ex.responseBody.use { it.write(data) }
        }
        val mediaRefreshCalls = AtomicInteger(0)
        server.createContext("/api/v1/media/urls") { ex ->
            mediaRefreshCalls.incrementAndGet()
            val respJson = """
                {
                  "code": 0,
                  "message": "success",
                  "data": {
                    "items": {
                      "uid-abc": {
                        "uid": "uid-abc",
                        "original": {
                          "file": {
                            "url": "$baseUrl/img/refreshed.jpg",
                            "fallbacks": []
                          }
                        }
                      }
                    },
                    "missing": []
                  }
                }
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, respJson.size.toLong())
            ex.responseBody.use { it.write(respJson) }
        }

        val registry = MediaFallbackRegistry()
        registry.register(
            uid = "uid-abc",
            preferredQuality = MediaFallbackRegistry.QUALITY_ORIGINAL,
            primaryUrl = "$baseUrl/img/primary.jpg",
            fallbacks = listOf("$baseUrl/img/fallback1.jpg"),
        )
        val config = NeoSekaiConfig(apiBaseUrl = "$baseUrl/api/v1")
        val client = OkHttpClient.Builder()
            .addInterceptor(ImageFallbackInterceptor(registry) { config })
            .build()

        client.newCall(Request.Builder().url("$baseUrl/img/primary.jpg").build()).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals("OK_IMAGE_BYTES", resp.body.string())
        }
        assertEquals(1, mediaRefreshCalls.get())
    }
}
