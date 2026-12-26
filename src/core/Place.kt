package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*

/** One printed line: which picture of the page it is on, its box in fractions of that picture, and its rough text. */
data class Line(val image: Int, val x0: Double, val y0: Double, val x1: Double, val y1: Double, val text: String)

/** Where a question stands on its page. */
data class Spot(val image: Int, val y0: Double, val y1: Double, val x0: Double = 0.0, val x1: Double = 1.0)

object Place {
    fun unpackLines(s: String?): List<Line> = s?.let { runCatching { Json.parseToJsonElement(it).jsonArray.map { e ->
        val a = e.jsonArray; fun n(i: Int) = a[i].jsonPrimitive.double
        Line(a[0].jsonPrimitive.int, n(1), n(2), n(3), n(4), a[5].text().orEmpty())
    } }.getOrNull() }.orEmpty()

    /** The run of lines that fits the question and its options best. A question cut by a column break has two spots. */
    fun find(question: String, options: List<String>, lines: List<Line>): List<Spot> {
        val wanted = BanglaText.grams(question + " " + options.joinToString(" "), 3)
        if (wanted.isEmpty() || lines.isEmpty()) return emptyList()
        val first = best(wanted, lines)?.let { (s, g) -> withOptions(s, options, lines) to g } ?: return emptyList()
        val left = wanted - first.second
        val out = mutableListOf(first.first)
        // The rest may stand at the top of the next column, or at the foot of the one before.
        if (left.size >= 8 && left.size > 0.35 * wanted.size) for ((image, top) in listOf(first.first.image + 1 to true, first.first.image - 1 to false)) {
            val there = lines.filter { it.image == image }
            val other = best(left, there) ?: continue
            val edge = if (top) other.first.y0 < 0.2 && first.first.y1 > 0.75 else other.first.y1 > 0.8 && first.first.y0 < 0.2
            if (edge && other.second.size >= 0.5 * left.size) { if (top) out += other.first else out.add(0, other.first); break }
        }
        return out
    }

    /** Options full of signs, such as roots, are read badly. Unclear lines right below the question are taken in until every option is seen. */
    private fun withOptions(s: Spot, options: List<String>, lines: List<Line>): Spot {
        val keys = options.map(BanglaText::key).filter { it.isNotEmpty() }
        val here = lines.filter { it.image == s.image }
        var seen = here.filter { it.y0 >= s.y0 - 0.001 && it.y1 <= s.y1 + 0.001 }.joinToString("") { BanglaText.key(it.text) }
        var out = s
        for (l in here.filter { it.y0 >= s.y1 - 0.012 && it.y1 > s.y1 + 0.004 }.sortedBy { it.y0 }.take(4)) {
            if (keys.all { it in seen }) break
            val text = BanglaText.key(l.text)
            val strange = BanglaText.words(l.text).count { w -> w.length > 2 && keys.none { BanglaText.key(w) in it } }
            if (strange > 2 || l.y0 - out.y1 > 0.03) break
            seen += text
            out = out.copy(y1 = maxOf(out.y1, l.y1), x0 = minOf(out.x0, l.x0), x1 = maxOf(out.x1, l.x1))
        }
        return out
    }

    /** A question that could not be recognised stands between its neighbours: numbers and spots in reading order. */
    fun between(before: Spot?, after: Spot?): List<Spot> = when {
        before == null || after == null || before.image != after.image || after.y0 - before.y1 < 0.015 -> emptyList()
        else -> listOf(Spot(before.image, before.y1, after.y0, minOf(before.x0, after.x0), maxOf(before.x1, after.x1)))
    }

    /** A question with everything below it until the next of [all] begins, also at the top of the next column. */
    fun reaching(spots: List<Spot>, all: Collection<List<Spot>>): List<Spot> {
        val s = spots.lastOrNull() ?: return spots
        fun next(image: Int, below: Double) = all.mapNotNull { it.firstOrNull() }.filter { it.image == image && it.y0 > below }.minOfOrNull { it.y0 }
        val end = next(s.image, s.y0 + 0.004)
        val out = spots.dropLast(1) + Spot(s.image, s.y0, maxOf(s.y1, end ?: minOf(1.0, s.y1 + 0.25)))
        val top = if (end == null && s.y1 > 0.8) next(s.image + 1, -1.0)?.takeIf { it > 0.02 } else null
        return if (top == null) out else out + Spot(s.image + 1, 0.0, minOf(top, 0.25))
    }

    private fun best(wanted: Set<Int>, lines: List<Line>): Pair<Spot, Set<Int>>? {
        var top: Triple<Double, Int, Int>? = null
        val grams = lines.map { BanglaText.grams(it.text, 3) }
        var from = 0; var sum = 0.0
        for (i in lines.indices) {
            if (i > 0 && lines[i].image != lines[i - 1].image) { sum = 0.0; from = i }
            val hit = grams[i].count { it in wanted }
            val value = hit - 0.8 * (grams[i].size - hit)
            if (sum <= 0) { sum = value; from = i } else sum += value
            if (sum > 0 && (top == null || sum > top.first)) top = Triple(sum, from, i)
        }
        val (_, a, b) = top ?: return null
        val found = (a..b).flatMapTo(HashSet()) { i -> grams[i].filter { it in wanted } }
        if (found.size < maxOf(3.0, 0.3 * wanted.size)) return null
        val used = lines.subList(a, b + 1)
        return Spot(lines[a].image, used.minOf { it.y0 }, used.maxOf { it.y1 }, used.minOf { it.x0 }, used.maxOf { it.x1 }) to found
    }

    /**
     * The printed explanation stands between a question and the next one, and may run on at the top of the next column.
     * [all] holds the spots of every question on the page, by question.
     */
    fun explanations(all: Map<Long, List<Spot>>, lines: List<Line>): Map<Long, List<Spot>> {
        val starts = all.values.mapNotNull { it.firstOrNull() }.groupBy { it.image }.mapValues { (_, v) -> v.map { it.y0 }.sorted() }
        fun strip(image: Int, from: Double, to: Double): Spot? = lines.filter { it.image == image && it.y0 >= from - 0.006 && it.y1 <= to + 0.012 }.takeIf { it.isNotEmpty() }
            ?.let { l -> Spot(image, maxOf(from, l.minOf { it.y0 }), minOf(to, l.maxOf { it.y1 }), l.minOf { it.x0 }, l.maxOf { it.x1 }) }?.takeIf { it.y1 - it.y0 > 0.008 }
        return all.mapValues { (_, spots) ->
            val s = spots.lastOrNull() ?: return@mapValues emptyList()
            val next = starts[s.image]?.firstOrNull { it > s.y1 - 0.004 }
            listOfNotNull(strip(s.image, s.y1, next ?: 1.0), if (next == null) starts[s.image + 1]?.firstOrNull()?.let { strip(s.image + 1, 0.0, it) } else null)
        }
    }

    private fun list(spots: List<Spot>) = buildJsonArray { spots.forEach { s -> addJsonArray { add(s.image); listOf(s.y0, s.y1, s.x0, s.x1).forEach { add(Math.round(it * 10000) / 10000.0) } } } }

    fun pack(spots: List<Spot>, explanation: List<Spot> = emptyList()): String = buildJsonObject { put("q", list(spots)); put("x", list(explanation)) }.toString()
}
