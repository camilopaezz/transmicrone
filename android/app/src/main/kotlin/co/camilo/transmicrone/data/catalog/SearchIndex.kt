package co.camilo.transmicrone.data.catalog

import co.camilo.transmicrone.domain.TextNorm

/** Accent- and case-folded text with runs of whitespace collapsed to one space. */
internal fun foldSearchText(value: String): String {
    val folded = TextNorm.fold(value)
    val result = StringBuilder(folded.length)
    var pendingSpace = false
    for (character in folded) {
        if (character.isWhitespace() || Character.isSpaceChar(character)) {
            pendingSpace = result.isNotEmpty()
        } else {
            if (pendingSpace) result.append(' ')
            result.append(character)
            pendingSpace = false
        }
    }
    return result.toString()
}

internal data class SearchHit<T>(val value: T, val rank: Int)

/**
 * Offline search over the packaged catalog. Lower ranks are better.
 *
 * Whole-text matches keep their original order: exact field (0), field prefix (1000), and
 * substring (2000). When the text does not appear as typed, the query is matched word by word,
 * in any order, against field words (3000 + cost). Words match exactly, by street abbreviation
 * (`cl` and `calle`), by prefix, or inside a longer word (`dorado` in `Eldorado`). Articles such
 * as `el` and `de` are optional. Typo matches rank last (4000 + cost).
 */
internal class SearchIndex<T>(values: List<T>, fields: (T) -> List<String>) {
    private val values: List<T> = values
    private val folded: List<List<String>>
    /** Token ids per entry, per field, so a query answered inside one field ranks first. */
    private val tokenIds: List<Array<IntArray>>
    private val vocabulary: Array<String>
    private val vocabularyIsWord: BooleanArray

    init {
        val ids = HashMap<String, Int>()
        val words = ArrayList<String>()
        val foldedFields = ArrayList<List<String>>(values.size)
        val entryTokens = ArrayList<Array<IntArray>>(values.size)
        for (value in values) {
            val texts = fields(value).map(::foldSearchText)
            foldedFields += texts
            entryTokens += Array(texts.size) { field ->
                val tokens = LinkedHashSet<String>()
                indexTokens(words(texts[field]), tokens)
                tokens.map { token -> ids.getOrPut(token) { words += token; words.size - 1 } }.toIntArray()
            }
        }
        folded = foldedFields
        tokenIds = entryTokens
        vocabulary = words.toTypedArray()
        vocabularyIsWord = BooleanArray(vocabulary.size) { vocabulary[it].all(Char::isLetter) }
    }

    /** [query] must already be folded with [foldSearchText]. */
    fun hits(query: String): List<SearchHit<T>> {
        if (query.isEmpty()) return emptyList()
        val terms = queryTerms(query)
        // Articles only narrow the search when nothing else was typed.
        val required = terms.filterNot { it.optional }.ifEmpty { terms }
        val costs = required.mapIndexed { index, term -> vocabularyCosts(term, typing = index == required.lastIndex) }
        val numbers = required.indices.filter { required[it].text.any(Char::isDigit) }
        val hits = ArrayList<SearchHit<T>>()
        for (index in values.indices) {
            val fieldsHere = folded[index]
            if (fieldsHere.any { it.contains(query) }) {
                hits += SearchHit(values[index], fieldsHere.minOf { wholeTextRank(it, query) })
                continue
            }
            wordRank(tokenIds[index], costs, numbers)?.let { hits += SearchHit(values[index], it) }
        }
        return hits
    }

    private fun wordRank(fields: Array<IntArray>, costs: List<IntArray>, numbers: List<Int>): Int? {
        if (costs.isEmpty()) return null
        var total = 0
        var typo = false
        for ((term, termCosts) in costs.withIndex()) {
            if (numbers.size > 1 && term in numbers) continue
            var best = NO_MATCH
            for (field in fields) best = minOf(best, bestCost(field, termCosts))
            if (best == NO_MATCH) return null
            if (best >= TYPO_COST) typo = true
            total += best
        }
        if (numbers.size > 1) {
            // Each typed number needs its own token: `7` and `72` cannot both use `72`.
            val tokens = fields.flatMap { it.asIterable() }.distinct()
            total += distinctCost(tokens, numbers.map { costs[it] }, 0, HashSet()) ?: return null
        }
        // Words spread over several fields, such as two destinations of one service, rank lower.
        val withinOneField = fields.any { field -> costs.all { bestCost(field, it) != NO_MATCH } }
        if (!withinOneField) total += SPREAD_COST
        return (if (typo) TYPO_TIER else WORD_TIER) + total
    }

    /** Cheapest assignment of distinct tokens to the terms from [term] on, or null. */
    private fun distinctCost(tokens: List<Int>, costs: List<IntArray>, term: Int, used: MutableSet<Int>): Int? {
        if (term == costs.size) return 0
        var best: Int? = null
        for (token in tokens) {
            val cost = costs[term][token]
            if (cost == NO_MATCH || token in used) continue
            used += token
            val rest = distinctCost(tokens, costs, term + 1, used)
            used -= token
            if (rest != null && (best == null || cost + rest < best)) best = cost + rest
        }
        return best
    }

    private fun bestCost(tokens: IntArray, costs: IntArray): Int {
        var best = NO_MATCH
        for (token in tokens) {
            val cost = costs[token]
            if (cost < best) best = cost
        }
        return best
    }

    /** [typing] marks the last word, which may still be incomplete. */
    private fun vocabularyCosts(term: Term, typing: Boolean): IntArray {
        val raw = term.text
        val isWord = raw.all(Char::isLetter)
        val maxEdits = if (!isWord) 0 else when {
            raw.length >= 8 -> 2
            raw.length >= 4 -> 1
            else -> 0
        }
        return IntArray(vocabulary.size) { id ->
            val word = vocabulary[id]
            when {
                word == raw -> 0
                word in term.synonyms -> 0
                // A finished number keeps its value: `7` matches `7a` but not `72`.
                word.startsWith(raw) && (typing || !raw.last().isDigit() || !word[raw.length].isDigit()) -> 1
                isWord && raw.length >= 4 && word.contains(raw) -> 2
                maxEdits > 0 && vocabularyIsWord[id] -> typoCost(raw, word, maxEdits)
                else -> NO_MATCH
            }
        }
    }

    private data class Term(val text: String, val synonyms: Set<String>, val optional: Boolean)

    private fun queryTerms(query: String): List<Term> = mergeInitials(words(query)).distinct().map { word ->
        // Only one-word synonyms: `ak` must not match any `carrera`.
        Term(word, SYNONYMS[word]?.takeIf { it.size == 1 }?.toSet().orEmpty(), word in OPTIONAL_WORDS)
    }

    companion object {
        private const val NO_MATCH = Int.MAX_VALUE
        private const val TYPO_COST = 3
        private const val SPREAD_COST = 2
        private const val WORD_TIER = 3000
        private const val TYPO_TIER = 4000

        private fun wholeTextRank(value: String, query: String): Int = when {
            value == query -> 0
            value.startsWith(query) -> 1000
            else -> 2000
        }

        private fun words(text: String): List<String> =
            text.split(NON_WORD).filter { it.isNotEmpty() }

        /** `c.c.` and `c c` become `cc`, so initials match their written-together form. */
        private fun mergeInitials(words: List<String>): List<String> {
            val result = ArrayList<String>(words.size)
            val run = StringBuilder()
            for (word in words) {
                if (word.length == 1 && word[0].isLetter()) {
                    run.append(word)
                } else {
                    if (run.isNotEmpty()) result += run.toString().also { run.clear() }
                    result += word
                }
            }
            if (run.isNotEmpty()) result += run.toString()
            return result
        }

        private fun indexTokens(fieldWords: List<String>, into: MutableSet<String>) {
            val merged = mergeInitials(fieldWords)
            into += fieldWords
            into += merged
            // Joined neighbours let `eldorado` find `El Dorado` and `puentelargo` find `Puente Largo`.
            for (i in 0 until merged.size - 1) {
                val (left, right) = merged[i] to merged[i + 1]
                if (left.all(Char::isLetter) && right.all(Char::isLetter)) into += left + right
            }
            for (word in merged) SYNONYMS[word]?.let { into += it }
            for ((phrase, short) in PHRASES) {
                for (i in 0..merged.size - phrase.size) {
                    if (merged.subList(i, i + phrase.size) == phrase) into += short
                }
            }
        }

        /** Optimal string alignment distance to [word] or one of its prefixes, or [NO_MATCH]. */
        private fun typoCost(query: String, word: String, maxEdits: Int): Int {
            val n = query.length
            if (word.length < n - maxEdits) return NO_MATCH
            val m = minOf(word.length, n + maxEdits)
            var previous2 = IntArray(m + 1)
            var previous = IntArray(m + 1) { it }
            var current = IntArray(m + 1)
            for (i in 1..n) {
                current[0] = i
                var rowMin = i
                for (j in 1..m) {
                    val substitution = if (query[i - 1] == word[j - 1]) 0 else 1
                    var value = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + substitution)
                    if (i > 1 && j > 1 && query[i - 1] == word[j - 2] && query[i - 2] == word[j - 1]) {
                        value = minOf(value, previous2[j - 2] + 1)
                    }
                    current[j] = value
                    if (value < rowMin) rowMin = value
                }
                if (rowMin > maxEdits) return NO_MATCH
                val recycled = previous2
                previous2 = previous
                previous = current
                current = recycled
            }
            // previous now holds distances from the whole query to each prefix of word.
            if (m == word.length && previous[m] <= maxEdits) return TYPO_COST + previous[m]
            var prefix = NO_MATCH
            for (j in maxOf(1, n - maxEdits)..m) prefix = minOf(prefix, previous[j])
            return if (prefix <= maxEdits) TYPO_COST + 1 + prefix else NO_MATCH
        }

        private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")

        private val OPTIONAL_WORDS = setOf("el", "la", "los", "las", "lo", "de", "del", "y", "e", "al", "a", "en")

        private val ABBREVIATIONS: Map<String, List<String>> = buildMap {
            fun group(full: String, vararg short: String) = short.forEach { put(it, listOf(full)) }
            group("avenida", "av", "avda", "avd")
            group("calle", "cl", "cll", "clle")
            group("carrera", "kr", "kra", "cra", "cr", "crr", "carr")
            group("transversal", "tv", "tr", "trans", "transv")
            group("diagonal", "dg", "diag")
            group("barrio", "br")
            group("parque", "pq", "pque")
            group("urbanizacion", "urb")
            group("estacion", "est")
            group("hospital", "hosp")
            group("universidad", "univ")
            group("conjunto", "conj")
            group("autopista", "aut", "autop")
            group("santa", "sta")
            put("ak", listOf("avenida", "carrera"))
            put("ac", listOf("avenida", "calle"))
            put("cc", listOf("centro", "comercial"))
        }

        private val NUMBER_WORDS = listOf(
            "primero", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho", "nueve", "diez",
            "once", "doce", "trece", "catorce", "quince", "dieciseis", "diecisiete", "dieciocho", "diecinueve",
            "veinte", "veintiuno", "veintidos", "veintitres", "veinticuatro", "veinticinco", "veintiseis",
            "veintisiete", "veintiocho", "veintinueve", "treinta", "treintaiuno",
        )

        /** Index-side expansions: an indexed abbreviation or numeral also indexes its full words. */
        private val SYNONYMS: Map<String, List<String>> = buildMap {
            putAll(ABBREVIATIONS)
            NUMBER_WORDS.forEachIndexed { index, word -> put((index + 1).toString(), listOf(word)) }
            put("primera", listOf("1"))
            put("primero", listOf("1"))
        }

        private val PHRASES: List<Pair<List<String>, String>> = listOf(
            listOf("avenida", "carrera") to "ak",
            listOf("avenida", "calle") to "ac",
            listOf("centro", "comercial") to "cc",
        )
    }
}
