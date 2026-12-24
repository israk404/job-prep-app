package com.israk.jobprep.core

import kotlin.math.max
import kotlin.math.min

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

/** Finds the two pages of an open book, and the two columns of a page. */
object Layout {
    private const val WORK_WIDTH = 1200
    private const val OVERLAP = 0.05

    fun cut(picture: GrayImage): List<PageCut> {
        val g = picture.shrinkTo(WORK_WIDTH)
        val ink = Ink(g)
        val fold = findFold(g) ?: middleGap(ink, g)
        val edges = if (fold == null) listOf(0 to g.w) else listOf(0 to fold, fold to g.w)
        return edges.map { (a, b) ->
            val page = Box(a.toDouble() / g.w, 0.0, b.toDouble() / g.w, 1.0)
            val gap = findColumnGap(ink, a, b)
            if (gap == null) PageCut(page, listOf(page)) else {
                val o = OVERLAP * (b - a)
                PageCut(page, listOf(page.copy(x1 = min(b.toDouble(), gap + o) / g.w), page.copy(x0 = max(a.toDouble(), gap - o) / g.w)))
            }
        }
    }

    /** The dark line where an open book folds, or null for a single page. */
    fun findFold(g: GrayImage): Int? {
        if (g.w < 1.15 * g.h) return null
        val y0 = (0.12 * g.h).toInt()
        val y1 = (0.90 * g.h).toInt()
        val dark = DoubleArray(g.w) { x ->
            var s = 0L
            for (y in y0 until y1) s += 255 - g.at(x, y)
            s.toDouble() / (y1 - y0)
        }
        val d = smooth(dark, max(3, g.w / 200))
        val best = ((0.40 * g.w).toInt() until (0.60 * g.w).toInt()).maxByOrNull { d[it] } ?: return null
        val median = d.sorted()[d.size / 2]
        return if (d[best] - median > 50) best else null
    }

    /** A wide picture whose fold is too faint to see still has a clear gap in the middle. */
    private fun middleGap(ink: Ink, g: GrayImage): Int? =
        if (g.w < 1.15 * g.h) null else findColumnGap(ink, 0, g.w, 0.42, 0.58)

    /** The emptiest upright line near the middle of a page, or null when there is one column. */
    private fun findColumnGap(ink: Ink, x0: Int, x1: Int, from: Double = 0.33, to: Double = 0.67): Int? {
        val w = x1 - x0
        if (w < 200) return null
        val y0 = (0.15 * ink.h).toInt()
        val y1 = (0.93 * ink.h).toInt()
        val p = smooth(DoubleArray(w) { ink.columnShare(x0 + it, y0, y1) }, max(3, w / 60))
        val best = ((from * w).toInt() until (to * w).toInt()).minByOrNull { p[it] } ?: return null
        val middle = p.slice((0.1 * w).toInt() until (0.9 * w).toInt()).sorted()
        val usual = middle[middle.size / 2]
        return if (usual > 0.02 && p[best] < 0.6 * usual) x0 + best else null
    }

    private fun smooth(a: DoubleArray, k: Int): DoubleArray {
        val sum = DoubleArray(a.size + 1)
        for (i in a.indices) sum[i + 1] = sum[i] + a[i]
        return DoubleArray(a.size) { i ->
            val lo = max(0, i - k / 2)
            val hi = min(a.size, i - k / 2 + k)
            (sum[hi] - sum[lo]) / (hi - lo)
        }
    }

    /** Marks pixels clearly darker than their surroundings, so shadows do not count as print. */
    private class Ink(g: GrayImage) {
        val h = g.h
        private val columns: Array<IntArray>

        init {
            val w = g.w
            val sum = LongArray((w + 1) * (h + 1))
            for (y in 0 until h) {
                var row = 0L
                for (x in 0 until w) {
                    row += g.at(x, y)
                    sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
                }
            }
            val r = 15
            columns = Array(w) { IntArray(h + 1) }
            for (y in 0 until h) {
                val a = max(0, y - r)
                val b = min(h, y + r + 1)
                for (x in 0 until w) {
                    val c = max(0, x - r)
                    val d = min(w, x + r + 1)
                    val total = sum[b * (w + 1) + d] - sum[a * (w + 1) + d] - sum[b * (w + 1) + c] + sum[a * (w + 1) + c]
                    val mean = total.toDouble() / ((b - a) * (d - c))
                    columns[x][y + 1] = columns[x][y] + if (g.at(x, y) < 0.86 * mean) 1 else 0
                }
            }
        }

        fun columnShare(x: Int, y0: Int, y1: Int): Double = (columns[x][y1] - columns[x][y0]).toDouble() / (y1 - y0)
    }
}
