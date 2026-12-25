package com.israk.jobprep.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** A small calculator, so the app itself can check what an AI has worked out. */
object Calc {
    /** The value of a calculation such as 1200*5*3/100, or null when it is none. */
    fun value(s: String): Double? = runCatching { Reader(plain(s)).all() }.getOrNull()?.takeIf { it.isFinite() }

    private val between = Regex("(?<=\\d),(?=\\d)")
    private fun plain(s: String) = BanglaText.asciiDigits(s).replace(between, "").replace('×', '*').replace('·', '*').replace('÷', '/').replace('−', '-').replace('–', '-').replace("√", "sqrt").replace("²", "^2").replace("³", "^3").replace("π", "3.14159265").replace("%", "/100").filter { !it.isWhitespace() }

    private class Reader(private val s: String) {
        private var i = 0
        private fun take(c: Char): Boolean = (i < s.length && s[i] == c).also { if (it) i++ }
        fun all(): Double = sum().also { if (i < s.length) throw IllegalArgumentException(s) }

        private fun sum(): Double { var v = product(); while (true) v = if (take('+')) v + product() else if (take('-')) v - product() else return v }
        private fun product(): Double { var v = power(); while (true) v = if (take('*')) v * power() else if (take('/')) v / power() else return v }
        private fun power(): Double { val v = one(); return if (take('^')) v.pow(power()) else v }
        private fun one(): Double {
            if (take('-')) return -power()
            if (take('+')) return power()
            var v = when {
                take('(') -> sum().also { if (!take(')')) throw IllegalArgumentException(s) }
                s.startsWith("sqrt", i) -> { i += 4; sqrt(one()) }
                else -> { val from = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++; s.substring(from, i).toDouble() }
            }
            while (take('!')) { if (v < 0 || v > 20 || v % 1 != 0.0) throw IllegalArgumentException(s); v = (1..v.toInt()).fold(1.0) { a, n -> a * n } }
            return v
        }
    }

    private val number = Regex("[-−]?\\d+(?:\\.\\d+)?(?:\\s+\\d+/\\d+|/\\d+)?")
    /** Signs and lone letters that make a text more than one number with its unit. */
    private val more = Regex("[\\^²³√:=+×÷*<>]|(?<![A-Za-z])[a-zA-Z](?![A-Za-z])")

    /** The one number an option holds, with how exact it is written, or null when the option is something else. */
    fun number(option: String): Pair<Double, Double>? {
        val s = BanglaText.asciiDigits(option).replace(between, "")
        val m = number.findAll(s).toList().singleOrNull() ?: return null
        if (more.containsMatchIn(s.removeRange(m.range))) return null
        val t = m.value.replace('−', '-'); val minus = t.startsWith("-"); val parts = t.removePrefix("-").trim().split(Regex("\\s+"))
        fun one(x: String): Double = x.split("/").let { if (it.size == 2) it[0].toDouble() / it[1].toDouble() else it[0].toDouble() }
        val v = parts.sumOf(::one).takeIf { it.isFinite() } ?: return null
        val places = if ('/' in t) 0 else t.substringAfter('.', "").length
        return (if (minus) -v else v) to if (places == 0) 1e-6 * max(1.0, abs(v)) else 0.5 / 10.0.pow(places) + 1e-9
    }

    /** True when [sum] leads to the option [answer] and to no other, false when it leads somewhere else, null when that cannot be told. */
    fun proves(sum: String?, options: List<String>, answer: Int): Boolean? {
        val v = sum?.let(::value) ?: return null
        val right = number(options.getOrNull(answer) ?: return null) ?: return null
        fun fits(n: Pair<Double, Double>, option: String) = abs(v - n.first) <= n.second || ('%' in option || "শতকরা" in option) && abs(v * 100 - n.first) <= n.second
        return fits(right, options[answer]) && options.withIndex().none { (i, o) -> i != answer && number(o)?.let { fits(it, o) } == true }
    }
}
