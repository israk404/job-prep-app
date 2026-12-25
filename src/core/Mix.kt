package com.israk.jobprep.core

/** How many questions of each subject a paper has. The app follows no single exam: it starts with a general mix and moves toward the person's own papers. */
class Mix(private val store: Store) {
    companion object {
        /** Between a BCS, a bank and a primary school paper. */
        val GENERAL = linkedMapOf("bangla" to 23, "english" to 23, "math" to 19, "bangladesh" to 13, "world" to 11, "computer" to 6, "science" to 6, "mental" to 3, "ethics" to 3, "geography" to 2)
        /** Questions per subject in a 200-question BCS paper, counted from the 50th BCS. */
        val BCS = linkedMapOf("bangla" to 30, "english" to 30, "bangladesh" to 25, "world" to 25, "math" to 20, "mental" to 15, "computer" to 15, "science" to 15, "ethics" to 15, "geography" to 10)
        val BANK = linkedMapOf("bangla" to 25, "english" to 25, "math" to 20, "bangladesh" to 10, "world" to 10, "computer" to 10)
        val PRIMARY = linkedMapOf("bangla" to 25, "english" to 25, "math" to 25, "bangladesh" to 10, "world" to 7, "science" to 4, "computer" to 4)
        /** A paper with fewer questions says little about the balance. */
        private const val PAPER = 20
        /** The general mix counts like this many papers. */
        private const val START = 3.0
        /** A subject the person has questions of is never forgotten, even when no paper asks it. */
        const val LEAST = 0.5
    }

    class Paper(val shares: Map<String, Double>)

    /** Each named exam with enough sorted questions, as shares of its subjects. */
    private fun papers(): List<Paper> =
        store.db.query("SELECT s.exam_id, q.subject, COUNT(DISTINCT q.id) FROM seen s JOIN question q ON q.id = s.question_id JOIN exam e ON e.id = s.exam_id WHERE e.named = 1 AND q.kind = 'mcq' AND q.review <> 2 AND q.subject IS NOT NULL GROUP BY 1, 2") { Triple(it.long(0), it.text(1)!!, it.int(2)) }
            .groupBy { it.first }.values.filter { p -> p.sumOf { it.third } >= PAPER }.map { p -> val n = p.sumOf { it.third }.toDouble(); Paper(p.associate { it.second to it.third / n }) }

    fun paperCount() = papers().size

    /** Weights that add up to about 100. */
    fun weights(pattern: String = "mine"): Map<String, Double> = when (pattern) {
        "bcs" -> share(BCS); "bank" -> share(BANK); "primary" -> share(PRIMARY)
        else -> {
            val all = papers(); val start = share(GENERAL)
            (start.keys + all.flatMap { it.shares.keys }).associateWith { s -> ((start[s] ?: 0.0) * START + all.sumOf { it.shares[s] ?: 0.0 } * 100) / (START + all.size) }
        }
    }

    private fun share(m: Map<String, Int>): Map<String, Double> { val n = m.values.sum(); return m.mapValues { it.value * 100.0 / n } }
}
