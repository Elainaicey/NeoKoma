package eu.kanade.tachiyomi.extension.all.neosekai

/**
 * Thread-safe bounded LRU registry mapping image URLs to their fallback mirror URLs and media UID,
 * enabling transparent mirror failover and POST /media/urls recovery inside OkHttp interceptors.
 */
class MediaFallbackRegistry(
    private val maxEntries: Int = 2048,
) {
    data class Entry(
        val uid: String,
        val preferredQuality: String,
        val primaryUrl: String,
        val fallbacks: List<String>,
    )

    private val lock = Any()
    private val urlToEntry = object : LinkedHashMap<String, Entry>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean {
            return size > maxEntries
        }
    }

    fun selectAndRegister(image: MediaImageDto?, preferredQuality: String): String? {
        if (image == null) return null
        val file = selectImageFile(image, preferredQuality) ?: return null
        val url = file.url.trim()
        if (url.isEmpty()) return null
        register(
            uid = image.uid,
            preferredQuality = preferredQuality,
            primaryUrl = url,
            fallbacks = file.fallbacks.map { it.trim() }.filter { it.isNotEmpty() && it != url }.distinct(),
        )
        return url
    }

    fun register(
        uid: String,
        preferredQuality: String,
        primaryUrl: String,
        fallbacks: List<String>,
    ) {
        val entry = Entry(
            uid = uid,
            preferredQuality = preferredQuality,
            primaryUrl = primaryUrl,
            fallbacks = fallbacks,
        )
        synchronized(lock) {
            urlToEntry[primaryUrl] = entry
        }
    }

    fun lookup(url: String): Entry? = synchronized(lock) {
        urlToEntry[url]
    }

    companion object {
        const val QUALITY_ORIGINAL = "original"
        const val QUALITY_LARGE = "large"
        const val QUALITY_MEDIUM = "medium"
        const val QUALITY_THUMB = "thumb"

        fun selectImageFile(image: MediaImageDto, preferredQuality: String): MediaFileDto? {
            val byName = image.styles.associateBy { it.name.lowercase() }
            val original = image.original?.file
            val large = byName[QUALITY_LARGE]?.file
            val medium = byName[QUALITY_MEDIUM]?.file
            val thumb = byName[QUALITY_THUMB]?.file

            val candidates = when (preferredQuality.lowercase()) {
                QUALITY_ORIGINAL -> listOf(original, large, medium, thumb)
                QUALITY_LARGE -> listOf(large, original, medium, thumb)
                QUALITY_MEDIUM -> listOf(medium, large, original, thumb)
                QUALITY_THUMB -> listOf(thumb, medium, large, original)
                else -> listOf(original, large, medium, thumb)
            }
            return candidates.firstOrNull { it != null && it.url.isNotBlank() }
        }
    }
}
