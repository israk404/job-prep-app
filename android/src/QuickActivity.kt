package com.israk.jobprep

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.israk.jobprep.core.Kind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Takes a text that was shared or marked in another app, without opening Job Prep itself: choose what it becomes, tap Add, and go on reading. */
class QuickActivity : SmallWindow() {
    private val makes = linkedSetOf(Kind.NOTE)
    private lateinit var words: EditText
    private lateinit var trouble: TextView
    private var sending = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val given = taken()
        add(text("Add to Job Prep", 19f, R.color.ink, true), 4)
        words = EditText(this).apply {
            setText(given); setTextColor(getColor(R.color.ink)); textSize = 16f; maxLines = 8; gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(dp(12), dp(10), dp(12), dp(10)); background = box(Color.TRANSPARENT, this@QuickActivity.getColor(R.color.rule))
        }
        add(words, 12)
        add(text("What shall it become?", 14f, R.color.soft), 14)
        val row = LinearLayout(this); add(row, 6)
        for ((k, label) in listOf(Kind.NOTE to "Note", Kind.WORD to "Words", Kind.MCQ to "MCQ", Kind.WRITTEN to "Written")) {
            val chip = text(label, 15f, R.color.ink).apply { gravity = Gravity.CENTER; minHeight = dp(46); setPadding(dp(4), dp(8), dp(4), dp(8)) }
            fun draw() { val on = k in makes; chip.background = box(getColor(if (on) R.color.ink else R.color.paper), getColor(if (on) R.color.ink else R.color.rule)); chip.setTextColor(getColor(if (on) R.color.paper else R.color.ink)); chip.contentDescription = label + if (on) ", chosen" else "" }
            chip.setOnClickListener { if (k in makes) makes.remove(k) else makes.add(k); draw() }
            draw()
            row.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (row.childCount > 0) leftMargin = dp(8) })
        }
        trouble = text(if (given.isEmpty()) "Only a link was shared. Mark the text on the page, then share or choose Job Prep." else "", 14f, R.color.soft); add(trouble, 10)
        val end = LinearLayout(this); add(end, 12)
        add(button("Cancel", false) { finish() }, 0, end, 1f); add(button("Add", true) { send(false) }, 0, end, 1.6f)
    }

    /** The words that were shared. Browsers often add a link, which is of no use here. */
    private fun taken(): String {
        val all = if (intent.action == Intent.ACTION_PROCESS_TEXT) intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty()
        else intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        return all.replace(Regex("https?://\\S+"), " ").trim().trim('"', '“', '”').trim().ifEmpty { intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim() }
    }

    private fun send(anyway: Boolean) {
        if (sending) return
        if (makes.isEmpty()) { trouble.text = "Choose at least one."; return }
        sending = true; trouble.text = ""
        val text = words.text.toString(); val kinds = makes.toList()
        worker.execute {
            val a = Json.parseToJsonElement(app.api.answer("addText", buildJsonObject { put("text", text); putJsonArray("makes") { kinds.forEach { add(it) } }; put("anyway", anyway) }.toString())).jsonObject
            val error = a["error"]?.jsonPrimitive?.content
            val had = (a["ok"]?.takeIf { it !is JsonNull }?.jsonObject)?.containsKey("had") == true
            if (error == null && !had) app.api.answer("start", "{}")
            runOnUiThread {
                sending = false
                if (error == null && !had) { Toast.makeText(this, "Added. It will wait in Review.", Toast.LENGTH_SHORT).show(); finish() }
                else trouble.text = error ?: "You already added this text."
            }
        }
    }
}
