package com.fm.assistant

object FmLog {
    private val sb = StringBuilder()

    @Volatile
    var listener: ((String) -> Unit)? = null

    /** ListenService চালু থাকলে এটা সেট থাকে; লেখা জোরে পড়ে শোনায় */
    @Volatile
    var speaker: ((String) -> Unit)? = null

    @Volatile
    var lastYou: String = ""

    @Volatile
    var lastFm: String = ""

    @Volatile
    var lastReport: String = ""

    /** মাইকে এখন কণ্ঠের জোর (0..1); অর্ব এটা দিয়ে নড়ে */
    @Volatile
    var level: Float = 0f

    @Synchronized
    fun add(line: String) {
        sb.append(line).append("\n")
        if (sb.length > 20000) sb.delete(0, sb.length - 15000)
        listener?.invoke(sb.toString())
    }

    fun you(text: String) {
        lastYou = text
        add("🗣 $text")
    }

    fun fm(text: String, speak: Boolean = false) {
        lastFm = text
        add("💬 $text")
        if (speak) speaker?.invoke(text)
    }

    fun done(text: String) {
        lastFm = text
        add("✅ $text")
        speaker?.invoke(text)
    }

    @Synchronized
    fun text(): String = sb.toString()
}
