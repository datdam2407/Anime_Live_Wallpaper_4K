package com.example.domain.model




import androidx.compose.runtime.Immutable




/**
 * Lightweight pre-built title index entry stored in RAM for instant (<5ms) Discover autocomplete.
 * Built once whenever a catalog updates so keystrokes perform zero Regex or Unicode normalization
 * per catalog item.
 */
@Immutable
data class TitleIndexEntry(
    val cleanTitle: String,
    val lowerTitle: String,
    val searchKey: String,
    val count: Int,
)




/**
 * Lightweight pre-built multi-facet suggestion entry stored in RAM for instant (<5ms) autocomplete
 * across Artworks, Live, 3D Spatial, AI Art, Double, Matching, Rating, and SearchScreen.
 * Built once when a catalog loads/updates so keystrokes perform ZERO Regex/Normalizer per item.
 */
@Immutable
data class PrebuiltSuggestionEntry(
    val label: String,
    val query: String,
    val lowerLabel: String,
    val searchKey: String,
    val type: SearchSuggestionType,
    val count: Int,
)




/**
 * Per-item pre-computed clean title fields stored alongside [TitleIndexEntry] so title-only
 * in-memory search executes in O(N) without calling Regex/Normalizer per item.
 */
internal data class IndexedTitleItem<T>(
    val item: T,
    val lowerTitle: String,
    val searchKey: String,
)




/**
 * Builds both the deduplicated [TitleIndexEntry] table (sorted by popularity desc, then title asc)
 * and the parallel [IndexedTitleItem] table in a single pass over [items].
 */
internal fun <T> buildTitleIndexSnapshot(
    items: List<T>,
    rawTitleSelector: (T) -> String,
): Pair<List<TitleIndexEntry>, List<IndexedTitleItem<T>>> {
    if (items.isEmpty()) return emptyList<TitleIndexEntry>() to emptyList()




    val indexedItems = ArrayList<IndexedTitleItem<T>>(items.size)
    // Map lowerTitle -> (canonical cleanTitle, searchKey, count)
    val grouped = LinkedHashMap<String, Triple<String, String, Int>>()




    for (item in items) {
        val cleanTitle = sanitizeWallpaperDisplayTitle(rawTitleSelector(item))
        if (cleanTitle.isEmpty()) {
            indexedItems.add(IndexedTitleItem(item = item, lowerTitle = "", searchKey = ""))
            continue
        }
        val lowerTitle = cleanTitle.lowercase()
        val searchKey = cleanTitle.toSearchKey()
        indexedItems.add(
            IndexedTitleItem(
                item = item,
                lowerTitle = lowerTitle,
                searchKey = searchKey,
            ),
        )
        val existing = grouped[lowerTitle]
        if (existing == null) {
            grouped[lowerTitle] = Triple(cleanTitle, searchKey, 1)
        } else {
            grouped[lowerTitle] = Triple(existing.first, existing.second, existing.third + 1)
        }
    }




    val entries = ArrayList<TitleIndexEntry>(grouped.size)
    for ((lowerTitle, triple) in grouped) {
        entries.add(
            TitleIndexEntry(
                cleanTitle = triple.first,
                lowerTitle = lowerTitle,
                searchKey = triple.second,
                count = triple.third,
            ),
        )
    }
    entries.sortWith(
        compareByDescending<TitleIndexEntry> { it.count }
            .thenBy { it.lowerTitle },
    )
    return entries to indexedItems
}




/**
 * Fast, zero-Regex token splitter over an already-lowercased query string.
 */
internal fun splitQueryTokensFast(lowerQuery: String): List<String> {
    if (lowerQuery.isEmpty()) return emptyList()
    val tokens = ArrayList<String>(4)
    val len = lowerQuery.length
    var start = -1
    for (i in 0 until len) {
        val ch = lowerQuery[i]
        val isWordChar = ch.isLetterOrDigit()
        if (isWordChar) {
            if (start < 0) start = i
        } else if (start >= 0) {
            tokens.add(lowerQuery.substring(start, i))
            start = -1
        }
    }
    if (start >= 0) {
        tokens.add(lowerQuery.substring(start, len))
    }
    return tokens
}




internal fun defaultPrebuiltTypePriority(type: SearchSuggestionType): Int = when (type) {
    SearchSuggestionType.SERIES -> 4
    SearchSuggestionType.CATEGORY -> 3
    SearchSuggestionType.TAG -> 2
    SearchSuggestionType.TITLE -> 1
}




/**
 * Pure O(N) autocomplete over a pre-built [PrebuiltSuggestionEntry] index in RAM with
 * ZERO per-item Regex or Unicode normalization.
 * Ranks matches strictly `exact` > `startsWith` > `contains` > optional `synonymAlias`,
 * then by [typePriority] descending, then [PrebuiltSuggestionEntry.count] descending,
 * then `lowerLabel` ascending.
 */
internal fun queryFastPrebuiltSuggestions(
    index: List<PrebuiltSuggestionEntry>,
    rawInput: String,
    limit: Int = 8,
    typePriority: (SearchSuggestionType) -> Int = ::defaultPrebuiltTypePriority,
    synonymAliases: Set<String> = emptySet(),
): List<LiveSearchSuggestion> {
    if (limit <= 0 || index.isEmpty()) return emptyList()
    val cleaned = sanitizeWallpaperDisplayTitle(rawInput.trim().removePrefix("#").trim())
    if (cleaned.isEmpty()) return emptyList()




    val queryLower = cleaned.lowercase()
    val queryKey = cleaned.toSearchKey()
    val tokens = splitQueryTokensFast(queryLower)
    val hasMultiTokens = tokens.size > 1
    val tokenKeys = if (hasMultiTokens) {
        tokens.map { it.toSearchKey() }.filter { it.isNotEmpty() }
    } else {
        emptyList()
    }




    data class MatchedEntry(
        val entry: PrebuiltSuggestionEntry,
        val matchTier: Int,
        val typeTier: Int,
    )




    val matched = ArrayList<MatchedEntry>(minOf(limit * 4, 64))
    val seenDedupKeys = HashSet<String>(minOf(limit * 4, 64))




    for (entry in index) {
        if (entry.count <= 0) continue
        val lower = entry.lowerLabel
        if (lower.isEmpty()) continue
        val key = entry.searchKey




        val matchTier = when {
            lower == queryLower || (queryKey.isNotEmpty() && key == queryKey) -> 3
            lower.startsWith(queryLower) || (queryKey.isNotEmpty() && key.startsWith(queryKey)) -> 2
            lower.contains(queryLower) ||
                    (queryKey.isNotEmpty() && key.contains(queryKey)) ||
                    (hasMultiTokens && tokens.all { tok -> lower.contains(tok) || key.contains(tok) }) ||
                    (tokenKeys.size > 1 && tokenKeys.all { tk -> key.contains(tk) }) -> 1
            synonymAliases.isNotEmpty() &&
                    entry.type == SearchSuggestionType.SERIES &&
                    key.isNotEmpty() &&
                    synonymAliases.any { alias -> key == alias || key.contains(alias) } -> 0
            else -> continue
        }




        val dedupKey = entry.type.name + ":" + entry.query.lowercase()
        if (!seenDedupKeys.add(dedupKey)) continue
        matched.add(
            MatchedEntry(
                entry = entry,
                matchTier = matchTier,
                typeTier = typePriority(entry.type),
            ),
        )
    }




    if (matched.isEmpty()) return emptyList()




    matched.sortWith(
        compareByDescending<MatchedEntry> { it.matchTier }
            .thenByDescending { it.typeTier }
            .thenByDescending { it.entry.count }
            .thenBy { it.entry.lowerLabel },
    )




    val result = ArrayList<LiveSearchSuggestion>(minOf(limit, matched.size))
    for (item in matched) {
        if (result.size >= limit) break
        val e = item.entry
        result.add(
            LiveSearchSuggestion(
                label = e.label,
                query = e.query,
                type = e.type,
                count = e.count,
            ),
        )
    }
    return result
}




/**
 * O(N) autocomplete over a pre-built [TitleIndexEntry] list with ZERO per-item Regex/Normalizer.
 * Prioritizes `exact` > `startsWith` > `contains` while preserving pre-sorted popularity order.
 */
internal fun queryFastTitleSuggestions(
    index: List<TitleIndexEntry>,
    rawInput: String,
    limit: Int = 8,
): List<LiveSearchSuggestion> {
    if (limit <= 0 || index.isEmpty()) return emptyList()
    val cleaned = sanitizeWallpaperDisplayTitle(rawInput.trim().removePrefix("#").trim())
    if (cleaned.isEmpty()) return emptyList()




    val queryLower = cleaned.lowercase()
    val queryKey = cleaned.toSearchKey()
    val tokens = splitQueryTokensFast(queryLower)
    val hasMultiTokens = tokens.size > 1
    val tokenKeys = if (hasMultiTokens) {
        tokens.map { it.toSearchKey() }.filter { it.isNotEmpty() }
    } else {
        emptyList()
    }




    val exact = ArrayList<LiveSearchSuggestion>(4)
    val startsWith = ArrayList<LiveSearchSuggestion>(limit)
    val contains = ArrayList<LiveSearchSuggestion>(limit)




    for (entry in index) {
        val lower = entry.lowerTitle
        val key = entry.searchKey
        val isExact = lower == queryLower || (queryKey.isNotEmpty() && key == queryKey)
        if (isExact) {
            exact.add(
                LiveSearchSuggestion(
                    label = entry.cleanTitle,
                    query = entry.cleanTitle,
                    type = SearchSuggestionType.TITLE,
                    count = entry.count,
                ),
            )
            continue
        }
        val isStartsWith = lower.startsWith(queryLower) ||
                (queryKey.isNotEmpty() && key.startsWith(queryKey))
        if (isStartsWith) {
            if (startsWith.size < limit) {
                startsWith.add(
                    LiveSearchSuggestion(
                        label = entry.cleanTitle,
                        query = entry.cleanTitle,
                        type = SearchSuggestionType.TITLE,
                        count = entry.count,
                    ),
                )
            }
            continue
        }
        if (contains.size < limit) {
            val isContains = lower.contains(queryLower) ||
                    (queryKey.isNotEmpty() && key.contains(queryKey)) ||
                    (hasMultiTokens && tokens.all { tok -> lower.contains(tok) || key.contains(tok) }) ||
                    (tokenKeys.size > 1 && tokenKeys.all { tk -> key.contains(tk) })
            if (isContains) {
                contains.add(
                    LiveSearchSuggestion(
                        label = entry.cleanTitle,
                        query = entry.cleanTitle,
                        type = SearchSuggestionType.TITLE,
                        count = entry.count,
                    ),
                )
            }
        }
    }




    val result = ArrayList<LiveSearchSuggestion>(limit)
    for (s in exact) {
        if (result.size >= limit) return result
        result.add(s)
    }
    for (s in startsWith) {
        if (result.size >= limit) return result
        result.add(s)
    }
    for (s in contains) {
        if (result.size >= limit) return result
        result.add(s)
    }
    return result
}




/**
 * O(N) title-only filtering directly in RAM over pre-computed [IndexedTitleItem] entries.
 * Supports exact cleanTitle matches, prefix matches, substring matches, and multi-token AND.
 * Ranked strictly `exact` > `startsWith` > `contains`.
 */
internal fun <T> filterIndexedTitlesInMemory(
    indexedItems: List<IndexedTitleItem<T>>,
    rawQuery: String,
): List<T> {
    if (indexedItems.isEmpty()) return emptyList()
    val cleaned = sanitizeWallpaperDisplayTitle(rawQuery.trim().removePrefix("#").trim())
    if (cleaned.isEmpty()) return emptyList()




    val queryLower = cleaned.lowercase()
    val queryKey = cleaned.toSearchKey()
    val tokens = splitQueryTokensFast(queryLower)
    val hasMultiTokens = tokens.size > 1
    val tokenKeys = if (hasMultiTokens) {
        tokens.map { it.toSearchKey() }.filter { it.isNotEmpty() }
    } else {
        emptyList()
    }




    val exactMatches = ArrayList<T>()
    val startsWithMatches = ArrayList<T>()
    val containsMatches = ArrayList<T>()




    for (entry in indexedItems) {
        val lower = entry.lowerTitle
        if (lower.isEmpty()) continue
        val key = entry.searchKey




        when {
            lower == queryLower || (queryKey.isNotEmpty() && key == queryKey) -> {
                exactMatches.add(entry.item)
            }
            lower.startsWith(queryLower) || (queryKey.isNotEmpty() && key.startsWith(queryKey)) -> {
                startsWithMatches.add(entry.item)
            }
            lower.contains(queryLower) ||
                    (queryKey.isNotEmpty() && key.contains(queryKey)) ||
                    (hasMultiTokens && tokens.all { tok -> lower.contains(tok) || key.contains(tok) }) ||
                    (tokenKeys.size > 1 && tokenKeys.all { tk -> key.contains(tk) }) -> {
                containsMatches.add(entry.item)
            }
        }
    }




    if (exactMatches.isEmpty() && startsWithMatches.isEmpty() && containsMatches.isEmpty()) {
        return emptyList()
    }
    val combined = ArrayList<T>(exactMatches.size + startsWithMatches.size + containsMatches.size)
    combined.addAll(exactMatches)
    combined.addAll(startsWithMatches)
    combined.addAll(containsMatches)
    return combined
}
