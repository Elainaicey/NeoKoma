package eu.kanade.tachiyomi.extension.all.neosekai

import eu.kanade.tachiyomi.source.model.SManga
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeoSekaiApiTest {

    @Test
    fun `extractDirectWorkId parses id prefix and both main and backup site URLs`() {
        assertEquals(246790L, NeoSekaiApi.extractDirectWorkId("id:246790"))
        assertEquals(246790L, NeoSekaiApi.extractDirectWorkId("ID：246790"))
        assertEquals(246790L, NeoSekaiApi.extractDirectWorkId("https://neosek.ai/manga/246790"))
        assertEquals(246790L, NeoSekaiApi.extractDirectWorkId("https://neosek.ai/manga/246790/681201"))
        assertEquals(252128L, NeoSekaiApi.extractDirectWorkId("https://neosekai.net/manga/252128"))
        assertEquals(544L, NeoSekaiApi.extractDirectWorkId("/manga/544"))
        assertNull(NeoSekaiApi.extractDirectWorkId("love"))
        assertNull(NeoSekaiApi.extractDirectWorkId("RJ01234567"))
    }

    @Test
    fun `parseTagTokens handles IDs, namespaces, aliases, quotes, and multi-word tags`() {
        val tokens = NeoSekaiApi.parseTagTokens(
            """187, f:黑丝，o:"全彩"$ ; parody:blue archive, -genre:爱情""",
        )
        assertEquals(5, tokens.size)

        assertEquals(187L, tokens[0].directId)
        assertEquals("female", tokens[1].namespace)
        assertEquals("黑丝", tokens[1].name)
        assertEquals("other", tokens[2].namespace)
        assertEquals("全彩", tokens[2].name)
        assertEquals("parody", tokens[3].namespace)
        assertEquals("blue archive", tokens[3].name)
        assertEquals("genre", tokens[4].namespace)
        assertEquals("爱情", tokens[4].name)
    }

    @Test
    fun `parseEnvelope decodes tag lookup and tag search responses and picks best match`() {
        val lookupJson = """
            {"code":0,"message":"success","data":{"id":187,"namespace":{"code":"other","name":"其他"},"name":"全彩","aliases":["full color"],"work_count":13225}}
        """.trimIndent()
        val lookup = NeoSekaiApi.parseEnvelope<TagLookupData>(lookupJson, hasToken = false)
        assertEquals(187L, lookup.id)
        assertEquals("other", lookup.namespace?.code)
        assertEquals("全彩", lookup.name)

        val searchJson = """
            {"code":0,"message":"success","data":{"items":[
              {"id":12204,"namespace":"genre","name":"黑丝","aliases":[],"work_count":79},
              {"id":18496,"namespace":"genre","name":"黑丝裤袜","aliases":[],"work_count":7},
              {"id":24039,"namespace":"female","name":"黑丝","aliases":[],"work_count":3}
            ]}}
        """.trimIndent()
        val search = NeoSekaiApi.parseEnvelope<TagSearchData>(searchJson, hasToken = false)
        assertEquals(12204L, NeoSekaiApi.pickBestTagMatch(search.items, "黑丝")?.id)
        assertEquals(24039L, NeoSekaiApi.pickBestTagMatch(search.items, "黑丝", namespace = "female")?.id)
    }

    @Test
    fun `buildSearchOrFilterUrl chooses search vs works vs rankings and attaches tag IDs`() {
        val config = NeoSekaiConfig(
            webBaseUrl = NeoSekaiConfig.BACKUP_SITE_URL,
            apiBaseUrl = "${NeoSekaiConfig.BACKUP_SITE_URL}/api/v1",
        )

        val searchUrl = NeoSekaiApi.buildSearchOrFilterUrl(
            config = config,
            query = "female:黑丝",
            filterState = SearchFilterState(
                categoryId = 1,
                ratings = listOf("r18", "r18g"),
                languages = listOf("zh", "ja"),
            ),
            cursor = "abc123",
            includeTagIds = listOf(187L, 12204L),
            excludeTagIds = listOf(112L),
        )
        assertEquals("neosekai.net", searchUrl.host)
        assertEquals("/api/v1/search", searchUrl.encodedPath)
        assertEquals("manga", searchUrl.queryParameter("content_type"))
        assertEquals("female:黑丝", searchUrl.queryParameter("q"))
        assertEquals("relevance", searchUrl.queryParameter("sort"))
        assertEquals("1", searchUrl.queryParameter("category"))
        assertEquals("187,12204", searchUrl.queryParameter("tag"))
        assertEquals("112", searchUrl.queryParameter("exclude_tag"))
        assertEquals("r18,r18g", searchUrl.queryParameter("rating"))
        assertEquals("zh,ja", searchUrl.queryParameter("language"))
        assertNull(searchUrl.queryParameter("filter"))
        assertEquals("abc123", searchUrl.queryParameter("cursor"))

        val browseUrl = NeoSekaiApi.buildSearchOrFilterUrl(
            config = config,
            query = "",
            filterState = SearchFilterState(
                sort = "hot",
                translationStatus = "translated",
                serialStatus = "completed",
            ),
            cursor = null,
            includeTagIds = listOf(187L),
        )
        assertEquals("/api/v1/works", browseUrl.encodedPath)
        assertEquals("hot", browseUrl.queryParameter("sort"))
        assertEquals("187", browseUrl.queryParameter("tag"))
        assertEquals("translated", browseUrl.queryParameter("translation_status"))
        assertEquals("completed", browseUrl.queryParameter("serial_status"))

        val rankUrl = NeoSekaiApi.buildSearchOrFilterUrl(
            config = config,
            query = "ignored",
            filterState = SearchFilterState(
                mode = SearchFilterState.MODE_RANKING,
                rankingMetric = "favorites",
                rankingPeriod = "week",
                ratings = listOf("all"),
            ),
            cursor = null,
        )
        assertEquals("/api/v1/rankings", rankUrl.encodedPath)
        assertEquals("favorites", rankUrl.queryParameter("metric"))
        assertEquals("week", rankUrl.queryParameter("period"))
        assertEquals("all", rankUrl.queryParameter("rating"))
    }

    @Test
    fun `shouldFetchOnce marks completed works and one-shot doujinshi but keeps ongoing serials updating`() {
        val completedManhwa = WorkDetailDto(
            id = 246790,
            category = CategoryDto(id = 25, code = "manhwa", name = "韩漫"),
            serialStatus = "completed",
            unitCount = 155,
        )
        assertTrue(NeoSekaiApi.shouldFetchOnce(completedManhwa))

        val oneShotDoujinshi = WorkDetailDto(
            id = 246445,
            category = CategoryDto(id = 1, code = "doujinshi", name = "同人志"),
            serialStatus = null,
            unitCount = 1,
        )
        assertTrue(NeoSekaiApi.shouldFetchOnce(oneShotDoujinshi))

        val ongoingDoujinshi = WorkDetailDto(
            id = 999,
            category = CategoryDto(id = 1, code = "doujinshi", name = "同人志"),
            serialStatus = "ongoing",
            unitCount = 1,
        )
        assertFalse(NeoSekaiApi.shouldFetchOnce(ongoingDoujinshi))

        val multiChapterCommercial = WorkDetailDto(
            id = 888,
            category = CategoryDto(id = 2, code = "commercial", name = "商业漫画"),
            serialStatus = null,
            unitCount = 12,
        )
        assertFalse(NeoSekaiApi.shouldFetchOnce(multiChapterCommercial))
    }

    @Test
    fun `parseEnvelope decodes live work detail and formats metadata accurately`() {
        val sampleJson = """
            {
              "code": 0,
              "message": "success",
              "data": {
                "id": 246790,
                "content_type": "manga",
                "category": { "id": 25, "code": "manhwa", "name": "韩漫" },
                "rating": "all",
                "title": "问题王子",
                "title_lang": "zh",
                "titles": [
                  { "text": "问题王子", "lang": "zh", "original": false },
                  { "text": "문제적 왕자님", "lang": "ko", "original": true }
                ],
                "aliases": ["问题性王子"],
                "description": "为拯救家族的阳光少女，邂逅美丽却致命的王子！",
                "language": "zh",
                "translation_status": "translated",
                "serial_status": "completed",
                "released_on": "2026-03-17",
                "unit_count": 155,
                "item_count": 16120,
                "size_bytes": 2509610669,
                "creators": [
                  { "id": 59577, "name": "선인장(CACTUS)", "roles": ["scenario", "illustrator"] },
                  { "id": 54245, "name": "솔체(Solche)", "roles": ["scenario"] }
                ],
                "tags": [
                  {
                    "namespace": { "code": "genre", "name": "类型" },
                    "entries": [{ "kind": "tag", "id": 4848, "name": "爱情" }]
                  }
                ],
                "stats": { "views": 200, "favorites": 42, "score": 9.5, "score_count": 10, "comments": 3, "likes": 15 },
                "viewer": { "can_read": true, "read_block_reason": null, "unlocked": false, "price": 58 }
              }
            }
        """.trimIndent()

        val detail = NeoSekaiApi.parseEnvelope<WorkDetailDto>(sampleJson, hasToken = false)
        assertEquals(246790L, detail.id)
        assertEquals(2509610669L, detail.sizeBytes)
        assertEquals(SManga.COMPLETED, NeoSekaiApi.mapSerialStatus(detail.serialStatus))

        val (author, artist) = NeoSekaiApi.formatAuthorsAndArtists(detail.creators)
        assertEquals("선인장(CACTUS), 솔체(Solche)", author)
        assertEquals("선인장(CACTUS)", artist)

        val namespacedGenres = NeoSekaiApi.formatGenres(detail, NeoSekaiConfig.TAG_FORMAT_NAMESPACED)
        assertEquals(listOf("韩漫", "genre:爱情"), namespacedGenres)

        val plainGenres = NeoSekaiApi.formatGenres(detail, NeoSekaiConfig.TAG_FORMAT_PLAIN)
        assertEquals(listOf("韩漫", "爱情"), plainGenres)

        val desc = NeoSekaiApi.formatDescription(detail)
        assertTrue(desc.contains("原名：문제적 왕자님"))
        assertTrue(desc.contains("别名：问题性王子"))
        assertTrue(desc.contains("155 话 / 共 16120 页"))
        assertTrue(desc.contains("评分 9.5 (10)"))
    }

    @Test
    fun `formatChapterName handles multi-chapter and single-chapter doujinshi`() {
        val multi = UnitDto(id = 681201, workId = 246790, sort = 0, title = "第1话", itemCount = 12)
        assertEquals("第1话", NeoSekaiApi.formatChapterName(multi, totalUnits = 155))

        val singleNumeric = UnitDto(id = 680463, workId = 246445, sort = 0, title = "4391373", itemCount = 31)
        assertEquals("正文 (31P)", NeoSekaiApi.formatChapterName(singleNumeric, totalUnits = 1))

        val singleBlank = UnitDto(id = 100, workId = 544, sort = 0, title = "", itemCount = 24)
        assertEquals("正文 (24P)", NeoSekaiApi.formatChapterName(singleBlank, totalUnits = 1))
    }

    @Test
    fun `MediaFallbackRegistry embeds and parses fragment metadata accurately`() {
        val registry = MediaFallbackRegistry()
        val image = MediaImageDto(
            uid = "lh5hbjry5pwe6dg7apg2wpaida",
            styles = listOf(
                MediaStyleDto("medium", 674, 960, MediaFileDto("https://cdn.example/medium.webp")),
                MediaStyleDto("large", 1348, 1920, MediaFileDto("https://cdn.example/large.webp", listOf("https://cdn2.example/large.webp"))),
            ),
            original = MediaVariantDto(2878, 4098, MediaFileDto("https://cdn.example/orig.jpg")),
        )

        val selected = registry.selectAndRegister(image, MediaFallbackRegistry.QUALITY_LARGE)
        assertEquals("https://cdn.example/large.webp#nk=lh5hbjry5pwe6dg7apg2wpaida&q=large", selected)
        assertEquals("https://cdn.example/large.webp", MediaFallbackRegistry.stripFragment(selected!!))

        val meta = MediaFallbackRegistry.parseFragmentMeta("nk=lh5hbjry5pwe6dg7apg2wpaida&q=large")
        assertNotNull(meta)
        assertEquals("lh5hbjry5pwe6dg7apg2wpaida", meta!!.uid)
        assertEquals("large", meta.preferredQuality)

        val entry = registry.lookup(selected)
        assertNotNull(entry)
        assertEquals(listOf("https://cdn2.example/large.webp"), entry!!.fallbacks)
    }

    @Test
    fun `parseEnvelope maps 10002 and 10003 errors to friendly messages`() {
        val err10002 = """{"code":10002,"message":"unauthorized","data":null}"""
        val exWithToken = runCatching {
            NeoSekaiApi.parseEnvelope<WorkListData>(err10002, hasToken = true)
        }.exceptionOrNull()
        assertNotNull(exWithToken)
        assertTrue(exWithToken is NeoSekaiApiException)
        assertTrue(exWithToken!!.message!!.contains("API Token"))

        val exGuest = runCatching {
            NeoSekaiApi.parseEnvelope<WorkListData>(err10002, hasToken = false)
        }.exceptionOrNull()
        assertNotNull(exGuest)
        assertTrue(exGuest!!.message!!.contains("需要登录"))

        val errScope = """{"code":10003,"message":"forbidden","data":{"reason":"token_scope"}}"""
        val exScope = runCatching {
            NeoSekaiApi.parseEnvelope<WorkListData>(errScope, hasToken = true)
        }.exceptionOrNull()
        assertNotNull(exScope)
        assertTrue(exScope!!.message!!.contains("浏览"))
    }

    @Test
    fun `parseMediaUrlsResponse handles both object map and array formats`() {
        val objectPayload = """
            {
              "code": 0,
              "message": "success",
              "data": {
                "items": {
                  "uid1": {
                    "uid": "uid1",
                    "original": { "file": { "url": "https://cdn1.example/a.jpg", "fallbacks": ["https://cdn2.example/a.jpg"] } }
                  }
                },
                "missing": []
              }
            }
        """.trimIndent()
        val mapResult = NeoSekaiApi.parseMediaUrlsResponse(objectPayload, hasToken = false)
        assertEquals("https://cdn1.example/a.jpg", mapResult["uid1"]?.original?.file?.url)

        val arrayPayload = """
            {
              "code": 0,
              "message": "success",
              "data": {
                "items": [
                  {
                    "uid": "uid2",
                    "original": { "file": { "url": "https://cdn1.example/b.jpg", "fallbacks": [] } }
                  }
                ],
                "missing": []
              }
            }
        """.trimIndent()
        val arrayResult = NeoSekaiApi.parseMediaUrlsResponse(arrayPayload, hasToken = false)
        assertEquals("https://cdn1.example/b.jpg", arrayResult["uid2"]?.original?.file?.url)
    }

    @Test
    fun `parseIsoDateToEpochMillis parses RFC3339 timestamps`() {
        val ts = NeoSekaiApi.parseIsoDateToEpochMillis("2026-12-10T01:50:11.284+08:00")
        assertTrue(ts > 0L)
        assertEquals(0L, NeoSekaiApi.parseIsoDateToEpochMillis(null))
        assertFalse(NeoSekaiApi.parseIsoDateToEpochMillis("invalid") > 0L)
    }
}
