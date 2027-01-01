package com.example.ui.util

import com.example.data.local.entity.SettingsEntity
import com.example.network.PornhubScraper
import com.example.network.StashScene
import com.example.network.XhamsterCatalogScraper
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Provider types supported for grouped Home catalogue rows and dedicated Home-style views.
 */
enum class ProviderCatalogType(
    val groupCatalogId: String,
    val displayName: String,
    val idPrefix: String
) {
    PORNHUB(
        groupCatalogId = ProviderCatalogueGrouping.GROUP_CATALOG_ID_PORNHUB,
        displayName = "Pornhub",
        idPrefix = PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX
    ),
    XHAMSTER(
        groupCatalogId = ProviderCatalogueGrouping.GROUP_CATALOG_ID_XHAMSTER,
        displayName = "XHamster",
        idPrefix = XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX
    );

    fun matchesCatalogId(catalogId: String): Boolean =
        catalogId.startsWith(idPrefix, ignoreCase = true)
}

object ProviderCatalogueGrouping {
    const val GROUP_CATALOG_ID_PORNHUB = "GROUP_PORNHUB"
    const val GROUP_CATALOG_ID_XHAMSTER = "GROUP_XHAMSTER"

    private val ISO_DATE_PATTERNS = arrayOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd",
        "yyyy/MM/dd"
    )

    private val threadLocalDateFormats: ThreadLocal<Array<SimpleDateFormat>> =
        object : ThreadLocal<Array<SimpleDateFormat>>() {
            override fun initialValue(): Array<SimpleDateFormat> {
                val utc = TimeZone.getTimeZone("UTC")
                return Array(ISO_DATE_PATTERNS.size) { index ->
                    SimpleDateFormat(ISO_DATE_PATTERNS[index], Locale.US).apply {
                        isLenient = false
                        timeZone = utc
                    }
                }
            }
        }

    fun isGroupCatalogId(catalogId: String): Boolean {
        val clean = catalogId.trim()
        return clean.equals(GROUP_CATALOG_ID_PORNHUB, ignoreCase = true) ||
            clean.equals(GROUP_CATALOG_ID_XHAMSTER, ignoreCase = true)
    }

    fun isGrouped(settings: SettingsEntity, provider: ProviderCatalogType): Boolean = when (provider) {
        ProviderCatalogType.PORNHUB -> settings.groupPornhubCatalogs
        ProviderCatalogType.XHAMSTER -> settings.groupXhamsterCatalogs
    }

    /**
     * Filters out deleted and disabled member IDs (case-insensitively) and orders the remaining
     * member IDs to match [catalogOrder], preserving base order for unranked items.
     */
    fun resolveOrderedActiveMemberIds(
        memberIds: List<String>,
        catalogOrder: List<String>,
        disabledCatalogIds: Collection<String>,
        deletedCatalogIds: Collection<String>
    ): List<String> {
        if (memberIds.isEmpty()) return emptyList()
        val disabledLower = disabledCatalogIds.mapTo(HashSet(disabledCatalogIds.size)) {
            it.trim().lowercase(Locale.US)
        }
        val deletedLower = deletedCatalogIds.mapTo(HashSet(deletedCatalogIds.size)) {
            it.trim().lowercase(Locale.US)
        }
        val activeIds = memberIds.filter { id ->
            val key = id.trim().lowercase(Locale.US)
            key.isNotEmpty() && key !in disabledLower && key !in deletedLower
        }
        if (activeIds.size <= 1 || catalogOrder.isEmpty()) return activeIds

        val baseIndexMap = HashMap<String, Int>(activeIds.size * 2)
        activeIds.forEachIndexed { idx, id -> baseIndexMap[id] = idx }
        val orderMap = HashMap<String, Int>(catalogOrder.size * 2)
        catalogOrder.forEachIndexed { idx, id ->
            val key = id.trim().lowercase(Locale.US)
            if (key.isNotEmpty() && !orderMap.containsKey(key)) {
                orderMap[key] = idx
            }
        }
        return activeIds.sortedWith(
            compareBy(
                { orderMap[it.trim().lowercase(Locale.US)] ?: (1000 + (baseIndexMap[it] ?: 0)) },
                { baseIndexMap[it] ?: 0 }
            )
        )
    }

    /**
     * Merges latest scenes from all active actor catalogues belonging to a provider
     * in a stable, deduplicated order:
     * 1. When every non-empty actor catalogue provides parseable timestamps, scenes are sorted
     *    newest-first across all actors (with undated scenes placed after in round-robin order).
     * 2. When timestamps are absent or only present on a subset of actors, scenes are interleaved
     *    round-robin across actors so one dated actor never monopolizes the front of the carousel.
     */
    fun mergeLatestScenes(
        orderedCatalogIds: List<String>,
        scenesByCatalogId: Map<String, List<StashScene>>,
        maxItems: Int = 60
    ): List<StashScene> {
        if (orderedCatalogIds.isEmpty()) return emptyList()

        val perCatalogLists = orderedCatalogIds.mapNotNull { id ->
            val list = scenesByCatalogId[id].orEmpty()
            if (list.isEmpty()) null else id to list
        }
        if (perCatalogLists.isEmpty()) return emptyList()

        data class IndexedScene(
            val scene: StashScene,
            val catalogRank: Int,
            val itemRank: Int,
            val parsedEpochMs: Long?
        )

        val deduped = LinkedHashMap<String, IndexedScene>()
        var catalogsWithTimestamps = 0

        perCatalogLists.forEachIndexed { catalogRank, (catalogId, scenes) ->
            var thisCatalogHasTimestamp = false
            scenes.forEachIndexed { itemRank, scene ->
                val key = sceneDedupKey(catalogId, scene)
                if (key.isEmpty() || deduped.containsKey(key)) return@forEachIndexed
                val ts = parseSceneDateEpochMs(scene.date)
                if (ts != null) thisCatalogHasTimestamp = true
                deduped[key] = IndexedScene(
                    scene = scene,
                    catalogRank = catalogRank,
                    itemRank = itemRank,
                    parsedEpochMs = ts
                )
            }
            if (thisCatalogHasTimestamp) catalogsWithTimestamps++
        }

        val useTimestampSort = catalogsWithTimestamps == perCatalogLists.size
        val ordered = if (useTimestampSort) {
            deduped.values.sortedWith(
                compareByDescending<IndexedScene> { it.parsedEpochMs != null }
                    .thenByDescending { it.parsedEpochMs ?: Long.MIN_VALUE }
                    .thenBy { it.itemRank }
                    .thenBy { it.catalogRank }
                    .thenBy { it.scene.id }
            )
        } else {
            // Pure round-robin interleave: actor1[0], actor2[0], ..., actor1[1], actor2[1], ...
            deduped.values.sortedWith(
                compareBy<IndexedScene> { it.itemRank }
                    .thenBy { it.catalogRank }
                    .thenBy { it.scene.id }
            )
        }

        return ordered
            .take(maxItems.coerceAtLeast(1))
            .map { it.scene }
    }

    private fun sceneDedupKey(catalogId: String, scene: StashScene): String {
        val id = scene.id.trim().lowercase(Locale.US)
        if (id.isNotEmpty()) return "id:$id"
        val url = scene.sceneUrls.firstOrNull()?.url.orEmpty().trim().lowercase(Locale.US)
        if (url.isNotEmpty()) return "url:$url"
        val title = scene.title.trim().lowercase(Locale.US)
        if (title.isEmpty()) return ""
        return "title:${catalogId.trim().lowercase(Locale.US)}:$title"
    }

    private fun parseSceneDateEpochMs(raw: String?): Long? {
        val clean = raw?.trim().orEmpty()
        if (clean.length < 8) return null
        val candidate = clean.take(35)
        val formats = threadLocalDateFormats.get() ?: return null
        for (format in formats) {
            val parsed = runCatching { format.parse(candidate)?.time }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return null
    }
}
