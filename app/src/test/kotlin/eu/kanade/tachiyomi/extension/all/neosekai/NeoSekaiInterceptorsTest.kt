package eu.kanade.tachiyomi.extension.all.neosekai

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class NeoSekaiInterceptorsTest {

    private fun stubResponse(
        request: Request,
        code: Int,
        body: String = "",
        contentType: String = "application/json",
        headers: Map<String, String> = emptyMap(),
    ): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error $code")
            .body(body.toResponseBody(contentType.toMediaType()))
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    @Test
    fun `AuthAndHeadersInterceptor injects Bearer token only for configured API host`() {
        var receivedAuth: String? = null
        var receivedLang: String? = null
        val apiTerminal = Interceptor { chain ->
            val req = chain.request()
            receivedAuth = req.header("Authorization")
            receivedLang = req.header("Accept-Language")
            stubResponse(req, 200, """{"code":0,"message":"success","data":{"items":[]}}""")
        }

        val apiConfig = NeoSekaiConfig(
            webBaseUrl = NeoSekaiConfig.BACKUP_SITE_URL,
            apiBaseUrl = "${NeoSekaiConfig.BACKUP_SITE_URL}/api/v1",
            apiToken = "acgp_test_token_123",
        )
        val client = OkHttpClient.Builder()
            .addInterceptor(AuthAndHeadersInterceptor { apiConfig })
            .addInterceptor(apiTerminal)
            .build()

        client.newCall(Request.Builder().url("https://neosekai.net/api/v1/works").build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertEquals("Bearer acgp_test_token_123", receivedAuth)
        assertTrue(receivedLang?.startsWith("zh-CN") == true)

        // Third-party CDN host must NOT receive Authorization header
        var leakedAuth: String? = "UNSET"
        val cdnClient = OkHttpClient.Builder()
            .addInterceptor(AuthAndHeadersInterceptor { apiConfig })
            .addInterceptor { chain ->
                leakedAuth = chain.request().header("Authorization")
                stubResponse(chain.request(), 200, "IMG", "image/jpeg")
            }
            .build()

        cdnClient.newCall(Request.Builder().url("https://cdn.hentai.wiki/e/abc/original.jpg").build()).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        assertNull(leakedAuth)
    }

    @Test
    fun `ApiRetryInterceptor retries business 10006 rate limit and succeeds`() {
        val attempts = AtomicInteger(0)
        val terminal = Interceptor { chain ->
            val req = chain.request()
            if (attempts.incrementAndGet() == 1) {
                stubResponse(
                    request = req,
                    code = 200,
                    body = """{"code":10006,"message":"rate limit","data":{"retry_after":1}}""",
                    headers = mapOf("Retry-After" to "1"),
                )
            } else {
                stubResponse(req, 200, """{"code":0,"message":"success","data":{"items":[]}}""")
            }
        }

        val slept = mutableListOf<Long>()
        val config = NeoSekaiConfig()
        val client = OkHttpClient.Builder()
            .addInterceptor(
                ApiRetryInterceptor(
                    configProvider = { config },
                    sleeper = { slept += it },
                ),
            )
            .addInterceptor(terminal)
            .build()

        client.newCall(Request.Builder().url("https://neosek.ai/api/v1/works").build()).execute().use { resp ->
            assertEquals(200, resp.code)
            assertTrue(resp.body.string().contains("\"code\":0"))
        }
        assertEquals(2, attempts.get())
        assertEquals(listOf(1000L), slept)
    }

    @Test
    fun `ImageFallbackInterceptor switches to fallback mirror then refreshes via POST media urls`() {
        val mediaRefreshCalls = AtomicInteger(0)
        val visitedUrls = mutableListOf<String>()
        val terminal = Interceptor { chain ->
            val req = chain.request()
            val url = MediaFallbackRegistry.stripFragment(req.url.toString())
            visitedUrls += url
            when (url) {
                "https://node1.hentai.wiki/primary.jpg" -> stubResponse(req, 502, "", "text/plain")
                "https://node2.hentai.wiki/fallback1.jpg" -> stubResponse(req, 410, "", "text/plain")
                "https://neosek.ai/api/v1/media/urls" -> {
                    mediaRefreshCalls.incrementAndGet()
                    stubResponse(
                        req,
                        200,
                        """
                        {
                          "code": 0,
                          "message": "success",
                          "data": {
                            "items": {
                              "uid-abc": {
                                "uid": "uid-abc",
                                "original": {
                                  "file": {
                                    "url": "https://node3.hentai.wiki/refreshed.jpg",
                                    "fallbacks": []
                                  }
                                }
                              }
                            },
                            "missing": []
                          }
                        }
                        """.trimIndent(),
                    )
                }
                "https://node3.hentai.wiki/refreshed.jpg" -> stubResponse(req, 200, "OK_IMAGE_BYTES", "image/jpeg")
                else -> stubResponse(req, 404, "", "text/plain")
            }
        }

        val registry = MediaFallbackRegistry()
        registry.register(
            uid = "uid-abc",
            preferredQuality = MediaFallbackRegistry.QUALITY_ORIGINAL,
            primaryUrl = "https://node1.hentai.wiki/primary.jpg",
            fallbacks = listOf("https://node2.hentai.wiki/fallback1.jpg"),
        )
        val config = NeoSekaiConfig()
        val client = OkHttpClient.Builder()
            .addInterceptor(ImageFallbackInterceptor(registry) { config })
            .addInterceptor(terminal)
            .build()

        client.newCall(Request.Builder().url("https://node1.hentai.wiki/primary.jpg#nk=uid-abc&q=original").build()).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals("OK_IMAGE_BYTES", resp.body.string())
        }
        assertEquals(1, mediaRefreshCalls.get())
        assertEquals(
            listOf(
                "https://node1.hentai.wiki/primary.jpg",
                "https://node2.hentai.wiki/fallback1.jpg",
                "https://neosek.ai/api/v1/media/urls",
                "https://node3.hentai.wiki/refreshed.jpg",
            ),
            visitedUrls,
        )
    }

    @Test
    fun `ImageFallbackInterceptor self-heals via fragment metadata even with cold registry after restart`() {
        val refreshCalls = AtomicInteger(0)
        val terminal = Interceptor { chain ->
            val req = chain.request()
            val url = MediaFallbackRegistry.stripFragment(req.url.toString())
            when (url) {
                "https://expired.hentai.wiki/large.webp" -> stubResponse(req, 410, "", "text/plain")
                "https://neosekai.net/api/v1/media/urls" -> {
                    refreshCalls.incrementAndGet()
                    stubResponse(
                        req,
                        200,
                        """
                        {
                          "code": 0,
                          "message": "success",
                          "data": {
                            "items": [
                              {
                                "uid": "uid-cold-99",
                                "styles": [
                                  {
                                    "name": "large",
                                    "width": 1348,
                                    "height": 1920,
                                    "file": {
                                      "url": "https://fresh.hentai.wiki/large.webp",
                                      "fallbacks": []
                                    }
                                  }
                                ]
                              }
                            ],
                            "missing": []
                          }
                        }
                        """.trimIndent(),
                    )
                }
                "https://fresh.hentai.wiki/large.webp" -> stubResponse(req, 200, "COLD_HEALED_OK", "image/webp")
                else -> stubResponse(req, 404, "", "text/plain")
            }
        }

        // Completely empty registry simulates cold restart
        val emptyRegistry = MediaFallbackRegistry()
        val config = NeoSekaiConfig(
            webBaseUrl = NeoSekaiConfig.BACKUP_SITE_URL,
            apiBaseUrl = "${NeoSekaiConfig.BACKUP_SITE_URL}/api/v1",
        )
        val client = OkHttpClient.Builder()
            .addInterceptor(ImageFallbackInterceptor(emptyRegistry) { config })
            .addInterceptor(terminal)
            .build()

        client.newCall(Request.Builder().url("https://expired.hentai.wiki/large.webp#nk=uid-cold-99&q=large").build()).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals("COLD_HEALED_OK", resp.body.string())
        }
        assertEquals(1, refreshCalls.get())
    }
}
