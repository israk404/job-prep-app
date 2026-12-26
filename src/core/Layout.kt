package com.israk.jobprep.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tan

/** A grey picture, one byte per pixel, 0 = black. */
class GrayImage(val w: Int, val h: Int, val px: ByteArray) {
    fun at(x: Int, y: Int): Int = px[y * w + x].toInt() and 0xFF

    fun shrinkTo(width: Int): GrayImage {
        if (w <= width) return this
        val nh = max(1, (h.toLong() * width / w).toInt())
        val out = ByteArray(width * nh)
        for (y in 0 until nh) {
            val y0 = (y.toLong() * h / nh).toInt()
            val y1 = max(y0 + 1, ((y + 1).toLong() * h / nh).toInt())
            for (x in 0 until width) {
                val x0 = (x.toLong() * w / width).toInt()
                val x1 = max(x0 + 1, ((x + 1).toLong() * w / width).toInt())
                var sum = 0L
                for (yy in y0 until y1) for (xx in x0 until x1) sum += at(xx, yy)
                out[y * width + x] = (sum / ((y1 - y0) * (x1 - x0))).toByte()
            }
        }
        return GrayImage(width, nh, out)
    }
}

/** A rectangle in fractions (0..1) of the whole picture. */
data class Box(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

data class PageCut(val page: Box, val columns: List<Box>)

/**
 * Finds the two pages of an open book, and the two columns of a page. It would rather leave a picture whole than cut through a question:
 * options that stand in two columns under each question look much like two columns of a page.
 */
object Layout {
    /** A wrong cut takes the options away from their question, a missing one only makes the letters a little smaller for the AI. */
    private const val CROSSED = 0.05
    private const val FEWEST_LINES = 8
    private const val BAND = 8

    /** [columns] = false leaves the columns of a page together, as a list of words needs it: word on the left, meaning on the right. */
    fun cut(picture: GrayImage, columns: Boolean = true): List<PageCut> {
        val g = ready(picture); val ink = Ink(g); fun whole() = listOf(page(ink, 0, g.w, columns))
        if (g.w < 1.15 * g.h) return whole()
        // No line of print runs over a fold. A dark thing in the middle of a picture is none.
        val fold = findFold(g)?.takeIf { f -> ink.gap(0, g.w, f.first.toDouble() / g.w - .03, f.last.toDouble() / g.w + .03).let { it == null || it.crossed < 2 * CROSSED && !it.options } }
        val (left, right) = fold?.let { it.first to it.last } ?: ink.gap(0, g.w, .40, .60)?.takeIf { it.splits && columns }?.let { it.left to it.right } ?: return whole()
        val pages = listOf(page(ink, 0, right, columns), page(ink, left, g.w, columns))
        // Two columns of one wide page are not two pages.
        if (fold == null && pages.all { it.columns.size == 1 }) return listOf(PageCut(Box(.0, .0, 1.0, 1.0), pages.map { it.page }))
        return pages
    }

    private fun ready(picture: GrayImage) = picture.shrinkTo(if (picture.w > picture.h) 2000 else 1400).upright()

    /** How many degrees a photo is turned to the right, or 0 when it is straight enough. */
    fun lean(picture: GrayImage): Double {
        val g = ready(picture); if (g.w < 200 || g.h < 200) return 0.0
        val (t, sure) = Ink(g).lean(0, g.w)
        return Math.toDegrees(atan(t)).takeIf { sure && abs(it) >= 0.9 } ?: 0.0
    }

    private fun page(ink: Ink, x0: Int, x1: Int, columns: Boolean): PageCut {
        val w = ink.w.toDouble(); val page = Box(x0 / w, 0.0, x1 / w, 1.0)
        val gap = (if (columns) ink.gap(x0, x1, .28, .72) else null)?.takeIf { it.splits } ?: return PageCut(page, listOf(page))
        val more = .012 * (x1 - x0)
        return PageCut(page, listOf(page.copy(x1 = min(x1.toDouble(), gap.right + more) / w), page.copy(x0 = max(x0.toDouble(), gap.left - more) / w)))
    }

    /** Where an open book folds: a dark line from top to bottom near the middle, which may lean a little. null when there is none. */
    fun findFold(g: GrayImage): IntRange? {
        val a = (.39 * g.w).toInt(); val n = (.61 * g.w).toInt() - a; val r = max(2, g.w / 400); val y0 = g.h / 10; val bands = (g.h * 82 / 100) / BAND
        if (g.w < 1.15 * g.h || bands < 20) return null
        val dark = Array(bands) { IntArray(n) }; val row = IntArray(g.w + 1)
        for (y in 0 until bands * BAND) {
            for (x in 0 until g.w) row[x + 1] = row[x] + 255 - g.at(x, y0 + y)
            for (i in 0 until n) dark[y / BAND][i] += (row[a + i + r + 1] - row[a + i - r]) / (2 * r + 1)
        }
        val paper = dark.flatMap { d -> d.filterIndexed { i, _ -> i % 7 == 0 } }.sorted().let { it[it.size / 2] } / BAND
        // Between lines of print there is paper, so a way through letters is never dark for long.
        val way = way(bands, n) { k, i -> 60 - (dark[k][i] / BAND - paper).coerceIn(0, 60) }
        return if ((0 until bands).count { dark[it][way[it]] / BAND - paper >= 45 } < .8 * bands) null else a + way.min()..a + way.max()
    }

    /** The cheapest way from top to bottom through [bands] rows of [n] places. It moves one place aside at most from row to row. */
    private fun way(bands: Int, n: Int, cost: (Int, Int) -> Int): IntArray {
        val step = Array(bands) { ByteArray(n) }; var sum = IntArray(n) { cost(0, it) * 100 }
        for (k in 1 until bands) sum = IntArray(n) { i ->
            var m = sum[i]; var d = 0
            if (i > 0 && sum[i - 1] + 1 < m) { m = sum[i - 1] + 1; d = -1 }
            if (i < n - 1 && sum[i + 1] + 1 < m) { m = sum[i + 1] + 1; d = 1 }
            step[k][i] = d.toByte(); m + cost(k, i) * 100
        }
        // Of equally good ones the one in the middle.
        val way = IntArray(bands); var i = sum.indices.minByOrNull { sum[it] * 4L + 100L * abs(it - n / 2) / n }!!
        for (k in bands - 1 downTo 0) { way[k] = i; i += step[k][i] }
        return way
    }

    /** Light letters on a dark screen are turned into dark letters on light paper. */
    private fun GrayImage.upright(): GrayImage {
        var sum = 0L
        for (b in px) sum += b.toInt() and 0xFF
        return if (sum / max(1, px.size) >= 100) this else GrayImage(w, h, ByteArray(px.size) { (255 - (px[it].toInt() and 0xFF)).toByte() })
    }

    /**
     * The emptiest way from top to bottom between two halves of a page. It may lean and bend a little, as photos do.
     * [crossed] is the share of printed rows it runs through, at so many [places]. [leftOnly] and [rightOnly] tell how many rows have print on one side only,
     * [level] how many lines on the right stand exactly beside one on the left.
     */
    class Gap(val left: Int, val right: Int, val crossed: Double, val places: Int, val leftLines: Int, val rightLines: Int, val leftOnly: Double, val rightOnly: Double, val level: Double) {
        /** Options in two columns: each line on the right belongs to one on the left, and beside the questions there is nothing. */
        val options get() = leftOnly > .10 && rightOnly < .35 * leftOnly && level > .7
        /** The lines of a table are thin, but there are many of them. */
        val splits get() = min(leftLines, rightLines) >= FEWEST_LINES && rightLines > .3 * leftLines && crossed <= CROSSED && places <= 2 + leftLines / 4 && !options
    }

    /** Marks pixels clearly darker than their surroundings, so shadows do not count as print. */
    class Ink(g: GrayImage) {
        val w = g.w
        val h = g.h
        private val on = BooleanArray(w * h)

        init {
            val sum = IntArray((w + 1) * (h + 1))
            for (y in 0 until h) {
                var row = 0
                for (x in 0 until w) {
                    row += g.at(x, y)
                    sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
                }
            }
            val r = 15
            for (y in 0 until h) {
                val a = max(0, y - r)
                val b = min(h, y + r + 1)
                for (x in 0 until w) {
                    val c = max(0, x - r)
                    val d = min(w, x + r + 1)
                    val total = sum[b * (w + 1) + d] - sum[a * (w + 1) + d] - sum[b * (w + 1) + c] + sum[a * (w + 1) + c]
                    on[y * w + x] = g.at(x, y) < 0.86 * total / ((b - a) * (d - c))
                }
            }
        }

        /** The lines of print in the best filled strip between two upright edges: how many there are, and how far they stand apart. */
        private fun lines(x0: Int, x1: Int, y0: Int = 0, y1: Int = h): Pair<Int, Int> {
            val wide = max(24, min(x1 - x0, (x1 - x0) / 4)); var most = emptyList<Int>()
            for (a in x0..max(x0, x1 - wide) step max(12, wide / 2)) {
                val starts = mutableListOf<Int>(); var run = 0
                for (y in y0 until y1) {
                    var n = 0
                    for (x in a until min(x1, a + wide)) if (on[y * w + x]) n++
                    if (n >= 3) { if (++run == 7) starts.add(y) } else run = 0
                }
                if (starts.size > most.size) most = starts
            }
            return most.size to (most.zipWithNext { a, b -> b - a }.sorted().let { it.getOrNull(it.size / 2) } ?: 30)
        }

        /** The same picture without long upright lines, which many books print between their columns. */
        private fun withoutRules(x0: Int, x1: Int, long: Int): BooleanArray {
            val out = on.copyOf()
            for (x in max(1, x0) until min(w - 1, x1)) {
                var start = -1; var last = -9
                fun end() { if (start >= 0 && last - start >= long) for (y in start..last) for (d in -1..1) out[y * w + x + d] = false }
                for (y in 0 until h) {
                    val i = y * w + x
                    if (!on[i] && !on[i - 1] && !on[i + 1]) continue
                    if (y - last > 6) { end(); start = y }
                    last = y
                }
                end()
            }
            return out
        }

        /** How sharply lines stand apart when they lean by [t], looked at in strips of a certain width, so bent pages do not matter. */
        private fun sharp(x0: Int, x1: Int, strip: Int, t: Double): Double {
            var v = 0.0
            for (a in x0 until x1 step strip) {
                val n = IntArray(h)
                for (x in a until min(x1, a + strip) step 4) {
                    val s = ((x - a) * t).roundToInt()
                    for (y in max(0, -s) until min(h, h - s)) if (on[(y + s) * w + x]) n[y]++
                }
                for (y in 1 until h) { val d = (n[y] - n[y - 1]).toDouble(); v += d * d }
            }
            return v
        }

        /** How much the lines of print lean, as rows per pixel to the right, and whether that is certain. */
        fun lean(x0: Int, x1: Int): Pair<Double, Boolean> {
            val wide = max(80, (x1 - x0) / 5); fun t(degrees: Double) = tan(Math.toRadians(degrees))
            val rough = (-16..16).map { it * .5 }.map { it to sharp(x0, x1, wide, t(it)) }; val top = rough.maxByOrNull { it.second }!!
            val fine = (-3..3).map { top.first + it * .25 }.maxByOrNull { sharp(x0, x1, (x1 - x0) / 2, t(it)) }!!
            return t(fine) to (top.second > 1.12 * rough[16].second && abs(top.first) < 8)
        }

        fun gap(x0: Int, x1: Int, from: Double, to: Double): Gap? {
            val wide = x1 - x0; val a = x0 + (from * wide).toInt(); val n = (to * wide).toInt() - (from * wide).toInt(); val bands = h / BAND
            if (wide < 200 || bands < 20) return null
            val pitch = lines(x0, x1).second.coerceIn(14, 120); val r = max(5, (.28 * pitch).roundToInt())
            val clean = withoutRules(x0, x1, max(60, 22 * pitch / 10))
            // What a way would run through: a gap narrower than between two words does not count as empty.
            val cost = Array(bands) { IntArray(n) }; val printed = IntArray(bands + 1); val row = IntArray(w + 1)
            for (y in 0 until bands * BAND) {
                for (x in 0 until w) row[x + 1] = row[x] + if (clean[y * w + x]) 1 else 0
                if (row[x0 + (.94 * wide).toInt()] - row[x0 + (.06 * wide).toInt()] > .004 * wide) printed[y / BAND + 1]++
                for (i in 0 until n) if (row[min(x1, a + i + r + 1)] - row[max(x0, a + i - r)] >= 2) cost[y / BAND][i]++
            }
            val way = way(bands, n) { k, i -> cost[k][i] }
            // A heading over both columns may stand at the top, a remark at the bottom.
            val hits = IntArray(bands + 1); for (k in 0 until bands) { hits[k + 1] = hits[k] + cost[k][way[k]]; printed[k + 1] += printed[k] }
            var top = 0; var bottom = bands; var best = 9.0
            for (t in 0..bands * 45 / 100) for (u in bands * 85 / 100..bands) {
                val p = printed[u] - printed[t]; if (p == 0 || p < .5 * printed[bands]) continue
                val s = (hits[u] - hits[t]).toDouble() / p + .02 * (t + bands - u) / bands
                if (s < best) { best = s; top = t; bottom = u }
            }
            val x = IntArray(bands) { a + way[it] }; val used = top until bottom; val lx = used.minOf { x[it] }; val rx = used.maxOf { x[it] }
            val places = used.count { cost[it][way[it]] > 0 && (it == top || cost[it - 1][way[it - 1]] == 0) }
            // Which rows have print on one side only, looking along the lines of a leaning photo.
            val t = lean(x0, x1).first; val left = BooleanArray(h); val right = BooleanArray(h); val edge = (.06 * wide).toInt(); val least = 3 + .004 * wide
            for (y in top * BAND until bottom * BAND) {
                val mid = x[y / BAND]; var l = 0; var q = 0
                for (xx in x0 + edge until x1 - edge) { val yy = y + ((xx - mid) * t).roundToInt(); if (yy in 0 until h && clean[yy * w + xx]) { if (xx < mid - r) l++ else if (xx > mid + r) q++ } }
                left[y] = l >= least; right[y] = q >= least
            }
            val near = max(4, pitch / 6); fun BooleanArray.near(y: Int) = (max(0, y - near)..min(h - 1, y + near)).any { this[it] }
            var both = 0; var lo = 0; var ro = 0
            for (y in max(0, right.indexOf(true))..max(0, right.lastIndexOf(true))) if (left[y] || right[y]) { both++; if (!right.near(y)) lo++; if (!left.near(y)) ro++ }
            fun middles(z: BooleanArray): List<Int> { val out = mutableListOf<Int>(); var s = -1; for (y in 0..h) if (y < h && z[y]) { if (s < 0) s = y } else if (s >= 0) { if (y - s in 5..2 * pitch) out.add((s + y) / 2); s = -1 }; return out }
            val ls = middles(left); val rs = middles(right)
            fun side(from: Int, to: Int) = lines(from, to, top * BAND, bottom * BAND).first
            return Gap(lx, rx, (hits[bottom] - hits[top]).toDouble() / max(1, printed[bottom] - printed[top]), places, side(x0, lx), side(rx, x1), lo.toDouble() / max(1, both), ro.toDouble() / max(1, both), rs.count { r1 -> ls.any { abs(it - r1) <= max(3, pitch / 5) } }.toDouble() / max(1, rs.size))
        }
    }
}
