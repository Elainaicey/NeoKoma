package eu.kanade.tachiyomi.extension.all.neosekai

/**
 * Thread-safe bounded LRU registry mapping image URLs to their fallback mirror URLs and media UID,
 * plus URL `#fragment` metadata (`#nk=<uid>&q=<quality>`) so media recovery via POST /media/urls
 * still works even after an app restart when in-memory caches are cold.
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

    data class FragmentMeta(
        val uid: String,
        val preferredQuality: String,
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
        val rawUrl = file.url.trim()
        if (rawUrl.isEmpty()) return null

        val cleanPrimary = stripFragment(rawUrl)
        val cleanFallbacks = file.fallbacks
            .map { stripFragment(it.trim()) }
            .filter { it.isNotEmpty() && it != cleanPrimary }
            .distinct()

        val taggedUrl = appendFragmentMeta(cleanPrimary, image.uid, preferredQuality)
        register(
            uid = image.uid,
            preferredQuality = preferredQuality,
            primaryUrl = cleanPrimary,
            fallbacks = cleanFallbacks,
        )
        return taggedUrl
    }

    fun register(
        uid: String,
        preferredQuality: String,
        primaryUrl: String,
        fallbacks: List<String>,
    ) {
        val cleanPrimary = stripFragment(primaryUrl)
        val entry = Entry(
            uid = uid,
            preferredQuality = preferredQuality,
            primaryUrl = cleanPrimary,
            fallbacks = fallbacks.map { stripFragment(it.trim()) }.filter { it.isNotEmpty() && it != cleanPrimary }.distinct(),
        )
        synchronized(lock) {
            urlToEntry[cleanPrimary] = entry
        }
    }

    fun lookup(url: String): Entry? {
        val clean = stripFragment(url)
        return synchronized(lock) {
            urlToEntry[clean]
        }
    }

    companion object {
        const val QUALITY_ORIGINAL = "original"
        const val QUALITY_LARGE = "large"
        const val QUALITY_MEDIUM = "medium"
        const val QUALITY_THUMB = "thumb"

        fun stripFragment(url: String): String {
            val idx = url.indexOf('#')
            return if (idx >= 0) url.substring(0, idx) else url
        }

        fun appendFragmentMeta(url: String, uid: String, preferredQuality: String): String {
            val cleanUid = uid.trim()
            if (cleanUid.isEmpty()) return url
            val base = stripFragment(url)
            val quality = preferredQuality.lowercase().ifBlank { QUALITY_ORIGINAL }
            return "$base#nk=$cleanUid&q=$quality"
        }

        fun parseFragmentMeta(fragment: String?): FragmentMeta? {
            if (fragment.isNullOrBlank()) return null
            var uid: String? = null
            var quality: String? = null
            fragment.split('&').forEach { part ->
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val key = part.substring(0, eq)
                    val value = part.substring(eq + 1)
                    when (key) {
                        "nk" -> uid = value.trim()
                        "q" -> quality = value.trim()
                    }
                }
            }
            val resolvedUid = uid?.takeIf { it.isNotEmpty() } ?: return null
            return FragmentMeta(
                uid = resolvedUid,
                preferredQuality = quality?.takeIf { it.isNotEmpty() } ?: QUALITY_ORIGINAL,
            )
        }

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
