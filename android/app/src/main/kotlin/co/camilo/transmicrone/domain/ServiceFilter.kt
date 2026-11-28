package co.camilo.transmicrone.domain

/**
 * Narrows a place's services by painted code or destination.
 *
 * Every query word must match. A word matches the start of the code (ignoring
 * hyphens and spaces, so `163` finds `16-3`), the start of any code part (`k86`
 * finds `M86-K86`), or the start of any destination word, ignoring case and
 * accents. Exact codes come first, then code matches, then destination-only
 * matches; the original order is kept within each group.
 */
object ServiceFilter {
    /** Places with more services than this offer the filter. */
    const val THRESHOLD = 12

    fun filter(services: List<ServicioOption>, query: String): List<ServicioOption> {
        val words = words(query)
        if (words.isEmpty()) return services
        return services.mapNotNull { option -> rank(option, words)?.let { option to it } }
            .sortedBy { it.second }
            .map { it.first }
    }

    private fun rank(option: ServicioOption, words: List<String>): Int? {
        val code = compact(option.painted)
        val codeParts = TextNorm.fold(option.painted).split(SEPARATOR).filter { it.isNotEmpty() }
        val destination = TextNorm.fold(option.destino).split(SEPARATOR).filter { it.isNotEmpty() }
        val whole = words.joinToString("")
        if (code == whole) return 0
        if (code.startsWith(whole)) return 1
        var best = 0
        for (word in words) {
            val wordRank = when {
                code == compact(word) -> 0
                code.startsWith(compact(word)) || codeParts.any { it.startsWith(word) } -> 1
                destination.any { it.startsWith(word) } -> 2
                else -> return null
            }
            best = maxOf(best, wordRank)
        }
        return best
    }

    private fun words(query: String): List<String> =
        TextNorm.fold(query).split(SEPARATOR).filter { it.isNotEmpty() }

    private fun compact(value: String): String = TextNorm.fold(value).replace(SEPARATOR, "")

    private val SEPARATOR = Regex("[^\\p{L}\\p{N}]+")
}
