package eu.kanade.tachiyomi.extension.all.neosekai

import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import java.time.OffsetDateTime
import java.util.Locale

class NeoSekaiApiException(
    val code: Int,
    override val message: String,
    val retryAfterSeconds: Long? = null,
) : IOException(message)

data class ParsedTagToken(
    val raw: String,
    val directId: Long? = null,
    val namespace: String? = null,
    val name: String = "",
) {
    val cacheKey: String
        get() = when {
            directId != null -> "id:$directId"
            !namespace.isNullOrBlank() -> "ns:${namespace.lowercase(Locale.ROOT)}:${name.lowercase(Locale.ROOT)}"
            else -> "q:${name.lowercase(Locale.ROOT)}"
        }
}

/**
 * Pure Kotlin API builder, JSON envelope parser, tag parser, and metadata formatter.
 * Kept completely decoupled from Android runtime classes for deterministic JVM unit testing.
 */
object NeoSekaiApi {

    const val CONTENT_TYPE_MANGA = "manga"
    const val DEFAULT_LIST_LIMIT = 20
    const val DEFAULT_ITEMS_LIMIT = 100
    const val MAX_RANKING_LIMIT = 100

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    val RETRYABLE_CODES: Set<Int> = setOf(10006, 10009, 72012)

    private val DIRECT_ID_REGEX = Regex(
        """^(?:id\s*[:：]\s*|https?://(?:www\.)?(?:neosek\.ai|neosekai\.net)/manga/|/?manga/)(\d+)(?:/.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val MANGA_URL_ID_REGEX = Regex("""/manga/(\d+)""")
    private val CHAPTER_URL_UNIT_REGEX = Regex("""/manga/\d+/(\d+)""")
    private val PURE_DIGITS_REGEX = Regex("""^\d+$""")
    private val TAG_SPLIT_REGEX = Regex("""[,，;；\r\n]+""")

    private val NAMESPACE_ALIASES: Map<String, String> = mapOf(
        "p" to "parody",
        "parody" to "parody",
        "t" to "genre",
        "genre" to "genre",
        "c" to "character",
        "character" to "character",
        "a" to "artist",
        "artist" to "artist",
        "g" to "circle",
        "circle" to "circle",
        "v" to "cv",
        "cv" to "cv",
        "f" to "female",
        "female" to "female",
        "m" to "male",
        "male" to "male",
        "x" to "mixed",
        "mixed" to "mixed",
        "o" to "other",
        "other" to "other",
    )

    private val ONE_SHOT_CATEGORY_CODES: Set<String> = setOf(
        "doujinshi",
        "artist_cg",
        "game_cg",
        "image_set",
        "cosplay",
        "other",
    )

    fun extractDirectWorkId(query: String): Long? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        return DIRECT_ID_REGEX.matchEntire(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    fun extractWorkIdFromMangaUrl(url: String): Long {
        return MANGA_URL_ID_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: throw IOException("无法解析作品 ID：$url")
    }

    fun extractUnitIdFromChapterUrl(url: String): Long {
        return CHAPTER_URL_UNIT_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: throw IOException("无法解析章节 ID：$url")
    }

    fun mangaPath(workId: Long): String = "/manga/$workId"

    fun chapterPath(workId: Long, unitId: Long): String = "/manga/$workId/$unitId"

    fun parseTagTokens(rawInput: String): List<ParsedTagToken> {
        if (rawInput.isBlank()) return emptyList()
        return rawInput
            .split(TAG_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { token ->
                val cleaned = token.removePrefix("-").trim()
                if (cleaned.isEmpty()) return@mapNotNull null

                if (PURE_DIGITS_REGEX.matches(cleaned)) {
                    val id = cleaned.toLongOrNull()
                    if (id != null && id > 0L) {
                        return@mapNotNull ParsedTagToken(raw = token, directId = id)
                    }
                }

                val colonIdx = cleaned.indexOfFirst { it == ':' || it == '：' }
                if (colonIdx > 0 && colonIdx < cleaned.lastIndex) {
                    val nsCandidate = cleaned.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
                    val normalizedNs = NAMESPACE_ALIASES[nsCandidate]
                    if (normalizedNs != null) {
                        val value = stripTagDecorators(cleaned.substring(colonIdx + 1))
                        if (value.isNotEmpty()) {
                            return@mapNotNull ParsedTagToken(
                                raw = token,
                                namespace = normalizedNs,
                                name = value,
                            )
                        }
                    }
                }

                val plainName = stripTagDecorators(cleaned)
                if (plainName.isEmpty()) {
                    null
                } else {
                    ParsedTagToken(raw = token, name = plainName)
                }
            }
            .distinctBy { it.cacheKey }
    }

    private fun stripTagDecorators(raw: String): String {
        var s = raw.trim()
        if (s.endsWith("$")) {
            s = s.dropLast(1).trim()
        }
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length - 1).trim()
        }
        return s
    }

    fun pickBestTagMatch(
        items: List<TagSearchItemDto>,
        name: String,
        namespace: String? = null,
    ): TagSearchItemDto? {
        if (items.isEmpty()) return null
        val scoped = if (!namespace.isNullOrBlank()) {
            items.filter { it.namespace.equals(namespace, ignoreCase = true) }.ifEmpty { items }
        } else {
            items
        }
        val exactName = scoped.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (exactName != null) return exactName
        val exactAlias = scoped.firstOrNull { item ->
            item.aliases.any { it.equals(name, ignoreCase = true) }
        }
        return exactAlias ?: scoped.firstOrNull()
    }

    fun buildPopularUrl(config: NeoSekaiConfig, cursor: String?): HttpUrl {
        val builder = "${config.apiBaseUrl}/works".toHttpUrl().newBuilder()
            .addQueryParameter("content_type", CONTENT_TYPE_MANGA)
            .addQueryParameter("sort", config.popularSort.ifBlank { "hot" })
            .addQueryParameter("limit", DEFAULT_LIST_LIMIT.toString())

        if (!cursor.isNullOrBlank()) {
            builder.addQueryParameter("cursor", cursor)
        }
        return builder.build()
    }

    fun buildLatestUrl(config: NeoSekaiConfig, cursor: String?): HttpUrl {
        val builder = "${config.apiBaseUrl}/works".toHttpUrl().newBuilder()
            .addQueryParameter("content_type", CONTENT_TYPE_MANGA)
            .addQueryParameter("sort", "latest")
            .addQueryParameter("limit", DEFAULT_LIST_LIMIT.toString())

        if (!cursor.isNullOrBlank()) {
            builder.addQueryParameter("cursor", cursor)
        }
        return builder.build()
    }

    fun buildSearchOrFilterUrl(
        config: NeoSekaiConfig,
        query: String,
        filterState: SearchFilterState,
        cursor: String?,
        includeTagIds: List<Long> = emptyList(),
        excludeTagIds: List<Long> = emptyList(),
    ): HttpUrl {
        if (filterState.mode == SearchFilterState.MODE_RANKING) {
            return buildRankingsUrl(config, filterState)
        }

        val trimmedQuery = query.trim()
        val isSearch = trimmedQuery.isNotEmpty()
        val endpoint = if (isSearch) "${config.apiBaseUrl}/search" else "${config.apiBaseUrl}/works"
        val builder = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("content_type", CONTENT_TYPE_MANGA)
            .addQueryParameter("limit", DEFAULT_LIST_LIMIT.toString())

        if (isSearch) {
            builder.addQueryParameter("q", trimmedQuery)
        }

        val effectiveSort = when {
            filterState.sort == null -> if (isSearch) "relevance" else "latest"
            !isSearch && filterState.sort == "relevance" -> "latest"
            else -> filterState.sort
        }
        builder.addQueryParameter("sort", effectiveSort)

        filterState.categoryId?.let {
            builder.addQueryParameter("category", it.toString())
        }
        if (includeTagIds.isNotEmpty()) {
            builder.addQueryParameter("tag", includeTagIds.distinct().joinToString(","))
        }
        if (excludeTagIds.isNotEmpty()) {
            builder.addQueryParameter("exclude_tag", excludeTagIds.distinct().joinToString(","))
        }
        if (filterState.ratings.isNotEmpty()) {
            builder.addQueryParameter("rating", filterState.ratings.joinToString(","))
        }
        if (filterState.languages.isNotEmpty()) {
            builder.addQueryParameter("language", filterState.languages.joinToString(","))
        }
        filterState.translationStatus?.let {
            builder.addQueryParameter("translation_status", it)
        }
        filterState.serialStatus?.let {
            builder.addQueryParameter("serial_status", it)
        }
        if (!cursor.isNullOrBlank()) {
            builder.addQueryParameter("cursor", cursor)
        }
        return builder.build()
    }

    fun buildRankingsUrl(config: NeoSekaiConfig, filterState: SearchFilterState): HttpUrl {
        val builder = "${config.apiBaseUrl}/rankings".toHttpUrl().newBuilder()
            .addQueryParameter("content_type", CONTENT_TYPE_MANGA)
            .addQueryParameter("metric", filterState.rankingMetric)
            .addQueryParameter("period", filterState.rankingPeriod)
            .addQueryParameter("limit", MAX_RANKING_LIMIT.toString())

        if (filterState.ratings.isNotEmpty()) {
            builder.addQueryParameter("rating", filterState.ratings.joinToString(","))
        }
        return builder.build()
    }

    fun buildTagLookupUrl(config: NeoSekaiConfig, namespace: String, name: String): HttpUrl {
        return "${config.apiBaseUrl}/tags/lookup".toHttpUrl().newBuilder()
            .addQueryParameter("namespace", namespace)
            .addQueryParameter("name", name)
            .build()
    }

    fun buildTagSearchUrl(
        config: NeoSekaiConfig,
        query: String,
        namespace: String? = null,
        pageSize: Int = 10,
    ): HttpUrl {
        val builder = "${config.apiBaseUrl}/tags".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("sort", "works")
            .addQueryParameter("page_size", pageSize.toString())
        if (!namespace.isNullOrBlank()) {
            builder.addQueryParameter("namespace", namespace)
        }
        return builder.build()
    }

    fun buildWorkDetailUrl(config: NeoSekaiConfig, workId: Long): HttpUrl {
        return "${config.apiBaseUrl}/works/$workId".toHttpUrl()
    }

    fun buildWorkUnitsUrl(config: NeoSekaiConfig, workId: Long): HttpUrl {
        return "${config.apiBaseUrl}/works/$workId/units".toHttpUrl()
    }

    fun buildUnitItemsUrl(
        config: NeoSekaiConfig,
        unitId: Long,
        start: Int,
        limit: Int = DEFAULT_ITEMS_LIMIT,
    ): HttpUrl {
        return "${config.apiBaseUrl}/units/$unitId/items".toHttpUrl().newBuilder()
            .addQueryParameter("start", start.toString())
            .addQueryParameter("limit", limit.coerceIn(1, DEFAULT_ITEMS_LIMIT).toString())
            .build()
    }

    fun buildMediaUrlsEndpoint(config: NeoSekaiConfig): HttpUrl {
        return "${config.apiBaseUrl}/media/urls".toHttpUrl()
    }

    inline fun <reified T> parseEnvelope(body: String, hasToken: Boolean): T {
        val envelope = try {
            json.decodeFromString<ApiEnvelope<T>>(body)
        } catch (e: SerializationException) {
            throw buildApiExceptionOrFallback(body, hasToken, e)
        }

        if (envelope.code != 0) {
            throw buildApiExceptionFromBody(envelope.code, envelope.message, body, hasToken)
        }

        return envelope.data ?: throw IOException("API 响应缺少 data 字段")
    }

    fun buildApiExceptionOrFallback(
        body: String,
        hasToken: Boolean,
        cause: Throwable,
    ): IOException {
        return try {
            val errEnvelope = json.decodeFromString<ApiEnvelope<ApiErrorData>>(body)
            if (errEnvelope.code != 0) {
                createFriendlyException(
                    code = errEnvelope.code,
                    message = errEnvelope.message,
                    errorData = errEnvelope.data,
                    hasToken = hasToken,
                )
            } else {
                IOException("解析接口响应失败：${cause.message}", cause)
            }
        } catch (_: Throwable) {
            IOException("解析接口响应失败：${cause.message}", cause)
        }
    }

    fun buildApiExceptionFromBody(
        code: Int,
        message: String,
        body: String,
        hasToken: Boolean,
    ): NeoSekaiApiException {
        val errorData = try {
            json.decodeFromString<ApiEnvelope<ApiErrorData>>(body).data
        } catch (_: Throwable) {
            null
        }
        return createFriendlyException(code, message, errorData, hasToken)
    }

    fun createFriendlyException(
        code: Int,
        message: String,
        errorData: ApiErrorData?,
        hasToken: Boolean,
    ): NeoSekaiApiException {
        val friendly = when (code) {
            10001 -> "请求参数错误：$message"
            10002 -> if (hasToken) {
                "API Token 无效、已过期或已吊销，请在插件设置中更新（/me/api-tokens）"
            } else {
                "该内容需要登录，请在插件设置中填写 API Token 或通过 WebView 登录"
            }
            10003 -> when (errorData?.reason) {
                "token_scope" -> "API Token 缺少「浏览」权限，请重新创建包含浏览权限的 Token"
                "session_only" -> "该操作仅支持在网页端执行"
                else -> "无权访问该内容：$message"
            }
            10004 -> "未找到该作品、章节或标签（可能已隐藏、删除或无权查看）"
            10006 -> {
                val wait = errorData?.retryAfter?.let { "（约 ${it}s 后恢复）" }.orEmpty()
                "请求过于频繁，已触发限流$wait，请稍后再试"
            }
            10009 -> "NeoSekai 站点正在维护中，请稍后再试"
            72012 -> "图床媒体服务暂时不可用，请稍后重试"
            77001 -> "搜索关键词过多（最多支持 20 个词），请精简搜索条件"
            else -> "API 错误 ($code)：${message.ifBlank { "未知错误" }}"
        }
        return NeoSekaiApiException(
            code = code,
            message = friendly,
            retryAfterSeconds = errorData?.retryAfter,
        )
    }

    fun parseMediaUrlsResponse(body: String, hasToken: Boolean): Map<String, MediaImageDto> {
        val raw = parseEnvelope<MediaUrlsRawData>(body, hasToken)
        val itemsEl = raw.items ?: return emptyMap()
        return when (itemsEl) {
            is JsonObject -> buildMap {
                itemsEl.forEach { (uid, el) ->
                    runCatching { json.decodeFromJsonElement<MediaImageDto>(el) }
                        .getOrNull()
                        ?.let { img -> put(img.uid.ifBlank { uid }, img) }
                }
            }
            is JsonArray -> buildMap {
                itemsEl.forEach { el ->
                    runCatching { json.decodeFromJsonElement<MediaImageDto>(el) }
                        .getOrNull()
                        ?.takeIf { it.uid.isNotBlank() }
                        ?.let { img -> put(img.uid, img) }
                }
            }
            else -> emptyMap()
        }
    }

    fun shouldFetchOnce(detail: WorkDetailDto): Boolean {
        val status = detail.serialStatus?.lowercase(Locale.ROOT)
        if (status == "completed") return true
        if (status == "ongoing") return false
        val categoryCode = detail.category?.code?.lowercase(Locale.ROOT)
        return detail.unitCount == 1 && categoryCode in ONE_SHOT_CATEGORY_CODES
    }

    fun formatAuthorsAndArtists(creators: List<CreatorDto>): Pair<String?, String?> {
        if (creators.isEmpty()) return null to null

        val authors = linkedSetOf<String>()
        val artists = linkedSetOf<String>()
        val fallback = linkedSetOf<String>()

        creators.forEach { creator ->
            val name = creator.name.trim()
            if (name.isEmpty()) return@forEach
            val roles = creator.roles.map { it.lowercase(Locale.ROOT) }.toSet()
            var assigned = false

            if (roles.any { it in setOf("author", "scenario", "circle", "studio") }) {
                authors += name
                assigned = true
            }
            if (roles.any { it in setOf("illustrator", "author") }) {
                artists += name
                assigned = true
            }
            if (!assigned) {
                fallback += name
            }
        }

        val authorStr = (authors.ifEmpty { fallback }).takeIf { it.isNotEmpty() }?.joinToString(", ")
        val artistStr = artists.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: authorStr
        return authorStr to artistStr
    }

    fun mapSerialStatus(serialStatus: String?): Int = when (serialStatus?.lowercase(Locale.ROOT)) {
        "ongoing" -> SManga.ONGOING
        "completed" -> SManga.COMPLETED
        else -> SManga.UNKNOWN
    }

    fun formatGenres(detail: WorkDetailDto, tagFormat: String): List<String> {
        val result = linkedSetOf<String>()
        detail.category?.name?.takeIf { it.isNotBlank() }?.let { result += it }

        if (detail.tags.isNotEmpty()) {
            detail.tags.forEach { group ->
                val nsCode = group.namespace.code.trim()
                group.entries.forEach { entry ->
                    val name = entry.name.trim()
                    if (name.isNotEmpty()) {
                        result += if (tagFormat == NeoSekaiConfig.TAG_FORMAT_NAMESPACED && nsCode.isNotEmpty()) {
                            "$nsCode:$name"
                        } else {
                            name
                        }
                    }
                }
            }
        } else {
            detail.tagHighlights.forEach { tag ->
                val name = tag.name.trim()
                if (name.isNotEmpty()) {
                    result += if (tagFormat == NeoSekaiConfig.TAG_FORMAT_NAMESPACED && tag.namespace.isNotBlank()) {
                        "${tag.namespace}:$name"
                    } else {
                        name
                    }
                }
            }
        }
        return result.toList()
    }

    fun formatDescription(detail: WorkDetailDto): String {
        val parts = mutableListOf<String>()
        detail.description?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }

        val meta = mutableListOf<String>()
        val originalTitle = detail.titles.firstOrNull { it.original && it.text.isNotBlank() }?.text
        if (!originalTitle.isNullOrBlank() && originalTitle != detail.title) {
            meta += "原名：$originalTitle"
        }
        if (detail.aliases.isNotEmpty()) {
            meta += "别名：${detail.aliases.filter { it.isNotBlank() }.joinToString(" / ")}"
        }
        if (detail.codes.isNotEmpty()) {
            val codes = detail.codes.mapNotNull { c ->
                c.value.trim().takeIf { it.isNotEmpty() }?.let { v ->
                    if (c.kind.isNotBlank()) "${c.kind.uppercase(Locale.ROOT)}: $v" else v
                }
            }
            if (codes.isNotEmpty()) {
                meta += "编号：${codes.joinToString(", ")}"
            }
        }

        val badges = buildList {
            detail.category?.name?.takeIf { it.isNotBlank() }?.let { add(it) }
            detail.rating?.takeIf { it.isNotBlank() }?.let { add(formatRatingLabel(it)) }
            detail.language?.takeIf { it.isNotBlank() }?.let { add(formatLanguageLabel(it)) }
            detail.translationStatus?.takeIf { it.isNotBlank() }?.let { add(formatTranslationLabel(it)) }
        }
        if (badges.isNotEmpty()) {
            meta += "属性：${badges.joinToString(" · ")}"
        }
        if (detail.itemCount > 0) {
            val countInfo = if (detail.unitCount > 1) {
                "${detail.unitCount} 话 / 共 ${detail.itemCount} 页"
            } else {
                "共 ${detail.itemCount} 页"
            }
            meta += "篇幅：$countInfo"
        }
        detail.releasedOn?.takeIf { it.isNotBlank() }?.let {
            meta += "发行日期：$it"
        }
        detail.stats?.let { stats ->
            val statParts = buildList {
                if (stats.score != null && stats.scoreCount > 0) {
                    add("评分 ${String.format(Locale.US, "%.1f", stats.score)} (${stats.scoreCount})")
                }
                if (stats.favorites > 0) add("收藏 ${stats.favorites}")
                if (stats.views > 0) add("浏览 ${stats.views}")
            }
            if (statParts.isNotEmpty()) {
                meta += "统计：${statParts.joinToString(" · ")}"
            }
        }
        if (detail.viewer?.canRead == false) {
            val reason = detail.viewer.readBlockReason?.takeIf { it.isNotBlank() } ?: "需要登录或权限"
            meta += "阅读提示：当前受限（$reason）"
        }

        if (meta.isNotEmpty()) {
            parts += meta.joinToString("\n")
        }
        return parts.joinToString("\n\n")
    }

    fun formatChapterName(unit: UnitDto, totalUnits: Int): String {
        val rawTitle = unit.title?.trim().orEmpty()
        val isGenericSingle = totalUnits == 1 && (rawTitle.isEmpty() || PURE_DIGITS_REGEX.matches(rawTitle))
        return when {
            isGenericSingle -> if (unit.itemCount > 0) "正文 (${unit.itemCount}P)" else "正文"
            rawTitle.isEmpty() -> {
                val base = "第 ${unit.sort + 1} 话"
                if (unit.itemCount > 0) "$base (${unit.itemCount}P)" else base
            }
            else -> rawTitle
        }
    }

    fun parseIsoDateToEpochMillis(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrDefault(0L)
    }

    private fun formatRatingLabel(code: String): String = when (code.lowercase(Locale.ROOT)) {
        "all" -> "全年龄"
        "r15" -> "R15"
        "r18" -> "R18"
        "r18g" -> "R18G"
        else -> code.uppercase(Locale.ROOT)
    }

    private fun formatLanguageLabel(code: String): String = when (code.lowercase(Locale.ROOT)) {
        "zh" -> "中文"
        "ja" -> "日语"
        "en" -> "英语"
        "ko" -> "韩语"
        "other" -> "其他语言"
        else -> code
    }

    private fun formatTranslationLabel(code: String): String = when (code.lowercase(Locale.ROOT)) {
        "original" -> "原版"
        "translated" -> "人工翻译"
        "machine" -> "机翻"
        else -> code
    }
}
