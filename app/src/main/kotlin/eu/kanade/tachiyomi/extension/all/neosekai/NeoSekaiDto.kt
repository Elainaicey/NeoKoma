package eu.kanade.tachiyomi.extension.all.neosekai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ApiEnvelope<T>(
    val code: Int = 0,
    val message: String = "",
    val data: T? = null,
)

@Serializable
data class ApiErrorData(
    val reason: String? = null,
    @SerialName("retry_after") val retryAfter: Long? = null,
)

@Serializable
data class WorkListData(
    val items: List<WorkListItemDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String? = null,
)

@Serializable
data class RankingListData(
    val metric: String? = null,
    val period: String? = null,
    val items: List<RankingEntryDto> = emptyList(),
)

@Serializable
data class RankingEntryDto(
    val rank: Int = 0,
    val value: Long = 0,
    val work: WorkListItemDto,
)

@Serializable
data class CategoryDto(
    val id: Int = 0,
    val code: String = "",
    val name: String = "",
)

@Serializable
data class CreatorDto(
    val id: Long = 0,
    val name: String = "",
    val roles: List<String> = emptyList(),
)

@Serializable
data class TagHighlightDto(
    val id: Long = 0,
    val namespace: String = "",
    val name: String = "",
)

@Serializable
data class WorkStatsDto(
    val views: Long = 0,
    val favorites: Long = 0,
    val score: Double? = null,
    @SerialName("score_count") val scoreCount: Int = 0,
    val comments: Long = 0,
    val likes: Long = 0,
)

@Serializable
data class UploaderDto(
    val id: Long = 0,
    val name: String = "",
    val deleted: Boolean = false,
)

@Serializable
data class MediaFileDto(
    val url: String = "",
    val fallbacks: List<String> = emptyList(),
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class MediaStyleDto(
    val name: String = "",
    val width: Int? = null,
    val height: Int? = null,
    val file: MediaFileDto,
)

@Serializable
data class MediaVariantDto(
    val width: Int? = null,
    val height: Int? = null,
    val file: MediaFileDto,
)

@Serializable
data class MediaImageDto(
    val uid: String = "",
    val width: Int? = null,
    val height: Int? = null,
    val styles: List<MediaStyleDto> = emptyList(),
    val original: MediaVariantDto? = null,
    val preview: Boolean = false,
    val restricted: String? = null,
)

@Serializable
data class WorkListItemDto(
    val id: Long,
    @SerialName("content_type") val contentType: String = "manga",
    val category: CategoryDto? = null,
    val rating: String? = null,
    val title: String = "",
    @SerialName("title_lang") val titleLang: String? = null,
    val cover: MediaImageDto? = null,
    val language: String? = null,
    @SerialName("translation_status") val translationStatus: String? = null,
    @SerialName("unit_count") val unitCount: Int = 0,
    @SerialName("item_count") val itemCount: Int = 0,
    val creators: List<CreatorDto> = emptyList(),
    @SerialName("tag_highlights") val tagHighlights: List<TagHighlightDto> = emptyList(),
    val stats: WorkStatsDto? = null,
    val uploader: UploaderDto? = null,
    @SerialName("serial_status") val serialStatus: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class WorkTitleDto(
    val text: String = "",
    val lang: String = "",
    val original: Boolean = false,
)

@Serializable
data class WorkCodeDto(
    val kind: String = "",
    val value: String = "",
)

@Serializable
data class TagNamespaceDto(
    val code: String = "",
    val name: String = "",
)

@Serializable
data class TagEntryDto(
    val kind: String = "tag",
    val id: Long = 0,
    val name: String = "",
)

@Serializable
data class TagGroupDto(
    val namespace: TagNamespaceDto,
    val entries: List<TagEntryDto> = emptyList(),
)

@Serializable
data class WorkViewerDto(
    @SerialName("can_read") val canRead: Boolean = true,
    @SerialName("read_block_reason") val readBlockReason: String? = null,
    val unlocked: Boolean = false,
    val price: Long? = null,
)

@Serializable
data class WorkDetailDto(
    val id: Long,
    @SerialName("content_type") val contentType: String = "manga",
    val category: CategoryDto? = null,
    val rating: String? = null,
    val title: String = "",
    @SerialName("title_lang") val titleLang: String? = null,
    val titles: List<WorkTitleDto> = emptyList(),
    val aliases: List<String> = emptyList(),
    val description: String? = null,
    val cover: MediaImageDto? = null,
    val language: String? = null,
    @SerialName("translation_status") val translationStatus: String? = null,
    @SerialName("serial_status") val serialStatus: String? = null,
    @SerialName("released_on") val releasedOn: String? = null,
    @SerialName("unit_count") val unitCount: Int = 0,
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
    val creators: List<CreatorDto> = emptyList(),
    val tags: List<TagGroupDto> = emptyList(),
    @SerialName("tag_highlights") val tagHighlights: List<TagHighlightDto> = emptyList(),
    val codes: List<WorkCodeDto> = emptyList(),
    val stats: WorkStatsDto? = null,
    val uploader: UploaderDto? = null,
    val viewer: WorkViewerDto? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class UnitListData(
    val items: List<UnitDto> = emptyList(),
)

@Serializable
data class UnitDto(
    val id: Long,
    @SerialName("work_id") val workId: Long = 0,
    val sort: Int = 0,
    val title: String? = null,
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("published_at") val publishedAt: String? = null,
    val status: String? = null,
    val likes: Int = 0,
)

@Serializable
data class UnitItemsData(
    val items: List<UnitItemDto> = emptyList(),
    val total: Int = 0,
    @SerialName("next_start") val nextStart: Int? = null,
)

@Serializable
data class UnitItemDto(
    val id: Long,
    @SerialName("unit_id") val unitId: Long = 0,
    val index: Int = 0,
    val kind: String = "image",
    val role: String? = null,
    val title: String? = null,
    val image: MediaImageDto? = null,
)

@Serializable
data class MediaUrlsRequest(
    val uids: List<String>,
)

@Serializable
data class MediaUrlsRawData(
    val items: JsonElement? = null,
    val missing: List<String> = emptyList(),
)

@Serializable
data class TagLookupData(
    val id: Long,
    val namespace: TagNamespaceDto? = null,
    val name: String = "",
    val aliases: List<String> = emptyList(),
)

@Serializable
data class TagSearchData(
    val items: List<TagSearchItemDto> = emptyList(),
)

@Serializable
data class TagSearchItemDto(
    val id: Long,
    val namespace: String = "",
    val name: String = "",
    val aliases: List<String> = emptyList(),
    @SerialName("work_count") val workCount: Long = 0,
)
