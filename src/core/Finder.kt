package com.israk.jobprep.core

data class Stored(val id: Long, val text: String, val options: List<String>, val written: Boolean = false)

/** Finds stored questions that look like a new one, quickly enough for tens of thousands of questions. */
class Finder {
    private val byId = LinkedHashMap<Long, Pair<Stored, IntArray>>()

    @Synchronized fun put(q: Stored) { byId[q.id] = q to BanglaText.grams(q.text, 3).toIntArray().also { it.sort() } }
    @Synchronized fun remove(id: Long) { byId.remove(id) }

    /** The best match, preferring SAME over RELATED. */
    @Synchronized fun find(text: String, options: List<String>, written: Boolean = false): Pair<Stored, QuestionMatch>? {
        val g = BanglaText.grams(text, 3).toIntArray().also { it.sort() }
        if (g.isEmpty()) return null
        var related: Stored? = null
        for ((q, h) in byId.values) {
            if (h.isEmpty() || minOf(g.size, h.size) < 0.45 * maxOf(g.size, h.size)) continue
            var i = 0; var j = 0; var both = 0
            while (i < g.size && j < h.size) when { g[i] == h[j] -> { both++; i++; j++ }; g[i] < h[j] -> i++; else -> j++ }
            if (both < 0.45 * (g.size + h.size - both)) continue
            when (if (written && q.written) Repeats.sameWritten(text, q.text) else if (written != q.written) QuestionMatch.RELATED else Repeats.compare(text, options, q.text, q.options)) {
                QuestionMatch.SAME -> return q to QuestionMatch.SAME
                QuestionMatch.RELATED -> if (related == null) related = q
                else -> {}
            }
        }
        return related?.let { it to QuestionMatch.RELATED }
    }
}
