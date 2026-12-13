package eu.kanade.tachiyomi.extension.all.neosekai

import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.ArrayDeque

/**
 * Simple sliding-window rate limiter for API calls to stay polite and avoid Cloudflare 503.
 */
class SlidingWindowRateLimitInterceptor(
    private val permits: Int = 4,
    private val periodMs: Long = 1000L,
    private val shouldLimit: (Request) -> Boolean,
) : Interceptor {

    private val lock = Any()
    private val timestamps = ArrayDeque<Long>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (shouldLimit(request)) {
            acquirePermit()
        }
        return chain.proceed(request)
    }

    private fun acquirePermit() {
        while (true) {
            val sleepMs: Long
            synchronized(lock) {
                val now = System.currentTimeMillis()
                while (timestamps.isNotEmpty() && now - timestamps.first() >= periodMs) {
                    timestamps.removeFirst()
                }
                if (timestamps.size < permits) {
                    timestamps.addLast(now)
                    return
                }
                sleepMs = (periodMs - (now - timestamps.first())).coerceAtLeast(1L)
            }
            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }
}

/**
 * Attaches Accept / Accept-Language headers and optional Bearer token ONLY to configured API host
 * (never leaking credentials to third-party image CDN hosts).
 */
class AuthAndHeadersInterceptor(
    private val configProvider: () -> NeoSekaiConfig,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val config = configProvider()
        val apiHost = config.apiBaseUrl.toHttpUrlOrNull()?.host

        if (apiHost == null || !request.url.host.equals(apiHost, ignoreCase = true)) {
            return chain.proceed(request)
        }

        val builder = request.newBuilder()
        if (request.header("Accept") == null) {
            builder.header("Accept", "application/json")
        }
        if (request.header("Accept-Language") == null) {
            builder.header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        }
        if (config.hasToken && request.header("Authorization") == null) {
            builder.header("Authorization", "Bearer ${config.apiToken}")
        }
        return chain.proceed(builder.build())
    }
}

/**
 * Retries transient API errors defined by official NeoSekai API docs:
 * HTTP 429 / 503 or JSON business codes {10006, 10009, 72012}, honoring Retry-After.
 */
class ApiRetryInterceptor(
    private val configProvider: () -> NeoSekaiConfig,
    private val maxRetries: Int = 2,
    private val maxRetryDelayMs: Long = 10_000L,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val apiHost = configProvider().apiBaseUrl.toHttpUrlOrNull()?.host
        val isApiRequest = apiHost != null &&
            request.url.host.equals(apiHost, ignoreCase = true) &&
            request.url.encodedPath.contains("/api/v1/")

        if (!isApiRequest) {
            return chain.proceed(request)
        }

        var attempt = 0
        var response = chain.proceed(request)

        while (attempt < maxRetries) {
            val delayMs = computeRetryDelayMs(response, attempt) ?: return response
            response.close()
            try {
                sleeper(delayMs.coerceAtMost(maxRetryDelayMs))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("重试被中断")
            }
            attempt++
            response = chain.proceed(request)
        }

        return response
    }

    private fun computeRetryDelayMs(response: Response, attempt: Int): Long? {
        val baseBackoffMs = (attempt + 1) * 1000L
        if (response.code == 429 || response.code == 503) {
            val headerWaitMs = response.header("Retry-After")?.toLongOrNull()?.times(1000L)
            return headerWaitMs ?: baseBackoffMs
        }

        val contentType = response.header("Content-Type")
            ?: response.body.contentType()?.toString()
            ?: ""
        if (!contentType.contains("json", ignoreCase = true)) {
            return null
        }

        val peekText = runCatching { response.peekBody(64 * 1024L).string() }.getOrNull() ?: return null
        if (!peekText.contains("\"code\"")) return null

        val envelope = runCatching {
            NeoSekaiApi.json.decodeFromString<ApiEnvelope<ApiErrorData>>(peekText)
        }.getOrNull() ?: return null

        if (envelope.code !in NeoSekaiApi.RETRYABLE_CODES) {
            return null
        }

        val retryAfterMs = response.header("Retry-After")?.toLongOrNull()?.times(1000L)
            ?: envelope.data?.retryAfter?.times(1000L)
        return retryAfterMs ?: baseBackoffMs
    }
}

/**
 * Intercepts image requests registered in [MediaFallbackRegistry] OR carrying `#nk=<uid>&q=<quality>`
 * URL fragment metadata (enabling cross-restart self-healing when the in-memory registry is cold):
 * 1) On primary failure (IOException, 403/404/410, or 5xx), tries all API-provided fallbacks[].
 * 2) If all mirrors fail (or registry is cold), refreshes image URLs via POST /media/urls using uid.
 */
class ImageFallbackInterceptor(
    private val registry: MediaFallbackRegistry,
    private val configProvider: () -> NeoSekaiConfig,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val fullUrl = originalRequest.url.toString()
        val entry = registry.lookup(fullUrl)
        val fragmentMeta = MediaFallbackRegistry.parseFragmentMeta(originalRequest.url.fragment)

        if (entry == null && fragmentMeta == null) {
            return chain.proceed(originalRequest)
        }

        val uid = entry?.uid?.takeIf { it.isNotBlank() } ?: fragmentMeta?.uid.orEmpty()
        val preferredQuality = entry?.preferredQuality?.takeIf { it.isNotBlank() }
            ?: fragmentMeta?.preferredQuality
            ?: MediaFallbackRegistry.QUALITY_ORIGINAL
        val cleanPrimary = MediaFallbackRegistry.stripFragment(fullUrl)

        var lastResponse: Response? = null
        var lastException: IOException? = null

        val candidateUrls = buildList {
            add(cleanPrimary)
            entry?.fallbacks?.forEach { add(MediaFallbackRegistry.stripFragment(it)) }
        }.distinct()

        for (candidate in candidateUrls) {
            try {
                val req = if (candidate == cleanPrimary) {
                    originalRequest
                } else {
                    originalRequest.newBuilder()
                        .url(candidate)
                        .removeHeader("Authorization")
                        .build()
                }
                val res = chain.proceed(req)
                if (res.isSuccessful) {
                    lastResponse?.close()
                    return res
                }
                if (!isRecoverableStatus(res.code)) {
                    lastResponse?.close()
                    return res
                }
                lastResponse?.close()
                lastResponse = res
            } catch (e: IOException) {
                lastException = e
            }
        }

        // All mirrors failed (or cold cache after restart) -> attempt official POST /media/urls refresh
        if (uid.isNotBlank()) {
            val refreshed = refreshMediaFile(chain, uid, preferredQuality)
            if (refreshed != null) {
                val refreshedUrls = buildList {
                    if (refreshed.url.isNotBlank()) add(MediaFallbackRegistry.stripFragment(refreshed.url.trim()))
                    addAll(refreshed.fallbacks.map { MediaFallbackRegistry.stripFragment(it.trim()) }.filter { it.isNotEmpty() })
                }.distinct().filterNot { it in candidateUrls }

                for (url in refreshedUrls) {
                    try {
                        val req = originalRequest.newBuilder()
                            .url(url)
                            .removeHeader("Authorization")
                            .build()
                        val res = chain.proceed(req)
                        if (res.isSuccessful) {
                            lastResponse?.close()
                            registry.register(
                                uid = uid,
                                preferredQuality = preferredQuality,
                                primaryUrl = refreshed.url.trim(),
                                fallbacks = refreshed.fallbacks,
                            )
                            return res
                        }
                        lastResponse?.close()
                        lastResponse = res
                    } catch (e: IOException) {
                        lastException = e
                    }
                }
            }
        }

        return lastResponse ?: throw (lastException ?: IOException("图片加载失败：所有图床节点均不可用"))
    }

    private fun refreshMediaFile(
        chain: Interceptor.Chain,
        uid: String,
        preferredQuality: String,
    ): MediaFileDto? {
        val config = configProvider()
        val payload = NeoSekaiApi.json.encodeToString(MediaUrlsRequest(uids = listOf(uid)))
        val reqBuilder = Request.Builder()
            .url(NeoSekaiApi.buildMediaUrlsEndpoint(config))
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        if (config.hasToken) {
            reqBuilder.header("Authorization", "Bearer ${config.apiToken}")
        }

        return runCatching {
            chain.proceed(reqBuilder.build()).use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body.string()
                val refreshedMap = NeoSekaiApi.parseMediaUrlsResponse(body, config.hasToken)
                val refreshedImage = refreshedMap[uid] ?: refreshedMap.values.firstOrNull()
                refreshedImage?.let { MediaFallbackRegistry.selectImageFile(it, preferredQuality) }
            }
        }.getOrNull()
    }

    private fun isRecoverableStatus(code: Int): Boolean {
        return code == 403 || code == 404 || code == 410 || code >= 500
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
