package dev.omalauncher.ui

import java.text.Normalizer

/*
 * Ranking for the bar: what's typed is either something to open or a prompt for an agent (../docs/SEARCH.md).
 * Tiers are 100 apart so a usage boost (under 100) reorders within a tier, never across. A name always beats a
 * keyword (a type such as "mini app", or another word for it), a keyword beats what an app's description says, and
 * a typo only shows what nothing else matched.
 */

private const val EXACT = 900
private const val PREFIX = 800
private const val WORD_PREFIX = 700
private const val INITIALS = 600
private const val SUBSTRING = 500
private const val KEYWORD = 400
private const val DESCRIPTION = 300
private const val SUBSEQUENCE = 200
private const val TYPO = 100

/** Words too common in descriptions to find anything by. */
private val STOP_WORDS = setOf("the", "and", "for", "with", "your", "you", "app", "apps", "from", "that", "this", "into", "all", "are", "its")

private val WORD_BREAK = Regex("[^\\p{L}\\p{N}]+")

/** Combining marks left behind by NFD, so "Café" and "cafe" compare equal. */
private val MARKS = Regex("\\p{M}+")

/** Lowercase with accents stripped. */
internal fun fold(s: String) = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

private fun words(s: String) = fold(s).split(WORD_BREAK).filter { it.isNotEmpty() }

/** How well app [name] matches [query]: 0 for no match, higher is better. */
internal fun matchScore(
    name: String,
    query: String,
): Int {
    val q = fold(query.trim())
    if (q.isEmpty()) return 0
    val n = fold(name)
    val nameWords = words(n)
    val queryWords = words(q)
    return when {
        n == q -> EXACT
        n.startsWith(q) -> PREFIX
        queryWords.isNotEmpty() && queryWords.all { w -> nameWords.any { it.startsWith(w) } } -> WORD_PREFIX
        queryWords.size == 1 && q.length >= 2 && nameWords.size > 1 && nameWords.joinToString("") { it.take(1) }.startsWith(q) -> INITIALS
        q in n -> SUBSTRING
        queryWords.size == 1 && isSubsequence(q, n) -> SUBSEQUENCE
        queryWords.size == 1 && q.length >= 4 && nameWords.any { nearlyStarts(it, q) } -> TYPO
        else -> 0
    }
}

/** How well one of [keywords] (a type, another word for it) matches [query]: [KEYWORD] or 0. "widgets" finds "widget". */
internal fun keywordScore(
    keywords: List<String>,
    query: String,
): Int {
    val q = fold(query.trim())
    val queryWords = words(q)
    // Punctuation alone ("??") has no words, and every keyword has all of none.
    if (q.length < 2 || queryWords.isEmpty()) return 0
    return if (keywords.any { k -> k.startsWith(q) || q.removeSuffix("s") == k || queryWords.all { w -> words(k).any { it.startsWith(w) } } }) KEYWORD else 0
}

/**
 * Whether [description] (what an app says it does, its category) has every word of [query]: [DESCRIPTION] or 0.
 * "navigation" finds Maps. Short and common words alone find nothing, so typing a name doesn't list half the apps.
 */
internal fun descriptionScore(
    description: String?,
    query: String,
): Int {
    if (description.isNullOrBlank()) return 0
    val queryWords = words(query).filter { it.length >= 3 && it !in STOP_WORDS }
    if (queryWords.isEmpty()) return 0
    val described = words(description)
    return if (queryWords.all { w -> described.any { it.startsWith(w) } }) DESCRIPTION else 0
}

/** Whether [word] starts with [typed] but for one letter wrong, missing, extra or swapped with the next ("spotfy"). */
private fun nearlyStarts(
    word: String,
    typed: String,
) = (typed.length - 1..typed.length + 1).any { n -> n <= word.length && editDistance(typed, word.take(n)) <= 1 }

/** Edits (insert, delete, change, swap two neighbours) between [a] and [b]. */
private fun editDistance(
    a: String,
    b: String,
): Int {
    val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
    for (i in 1..a.length) {
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
    }
    return d[a.length][b.length]
}

private fun isSubsequence(
    needle: String,
    hay: String,
): Boolean {
    var i = 0
    for (c in hay) if (i < needle.length && c == needle[i]) i++
    return i == needle.length
}

/**
 * Whether Enter should open the top app rather than ask the agent: a short query
 * (two words at most, one line) that names the app well. Sentences go to the agent.
 */
internal fun isStrongMatch(
    score: Int,
    query: String,
) = score >= INITIALS && '\n' !in query && words(query).size <= 2

/**
 * [items] that match [query], best first; [boost] (0–99, e.g. from recent use) breaks ties within a tier.
 * An [alias] matches too, scored on its own, so it adds matches without demoting what [name] matches; so do
 * [keywords], below any name, and [description], below those.
 */
internal fun <T> rankMatches(
    items: List<T>,
    query: String,
    name: (T) -> String,
    boost: (T) -> Int = { 0 },
    alias: (T) -> String? = { null },
    keywords: (T) -> List<String> = { emptyList() },
    description: (T) -> String? = { null },
): List<Pair<T, Int>> =
    items
        .map {
            it to
                maxOf(
                    matchScore(name(it), query),
                    alias(it)?.let { a -> matchScore(a, query) } ?: 0,
                    keywordScore(keywords(it), query),
                    descriptionScore(description(it), query),
                )
        }
        .filter { it.second > 0 }
        .sortedWith(
            compareByDescending<Pair<T, Int>> { it.second + boost(it.first).coerceIn(0, 99) }
                .thenBy { name(it.first).length }
                .thenBy { fold(name(it.first)) },
        )
