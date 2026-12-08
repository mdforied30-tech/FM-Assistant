package com.fm.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue

class AssistantAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AssistantAccessibilityService? = null

        @Volatile
        var running = false

        @Volatile
        var stopRequested = false

        const val MAX_STEPS = 45

        private val STOP_WORDS = listOf(
            "stop", "cancel", "থামো", "থামাও", "থাম", "চুপ", "বন্ধ করো", "বন্ধ কর", "বাদ দাও"
        )

        private val ANALYSIS_WORDS = listOf(
            "অ্যানালা", "এনালা", "analy", "পোস্ট", "post", "পড়", "read", "সামারি", "summar",
            "রিপোর্ট", "report", "বিশ্লেষণ"
        )

        private val OPEN_WORDS = listOf(
            "খোলো", "খুলো", "খোল", "ওপেন", "open", "চালু করো", "চালু কর", "launch", "চালাও", "যাও"
        )

        private val ALIASES = mapOf(
            "ফেসবুক" to "facebook", "হোয়াটসঅ্যাপ" to "whatsapp", "হোয়াটস অ্যাপ" to "whatsapp",
            "হোয়াটসআপ" to "whatsapp", "ইউটিউব" to "youtube", "মেসেঞ্জার" to "messenger",
            "ক্রোম" to "chrome", "গ্যালারি" to "gallery", "ক্যামেরা" to "camera",
            "সেটিংস" to "settings", "টিকটক" to "tiktok", "ইনস্টাগ্রাম" to "instagram",
            "ম্যাপ" to "maps", "ক্যাপকাট" to "capcut", "জিমেইল" to "gmail",
            "টেলিগ্রাম" to "telegram", "ক্যালকুলেটর" to "calculator"
        )
    }

    private val nodes = ArrayList<AccessibilityNodeInfo>()
    private val queue = LinkedBlockingQueue<Pair<String, String>>()
    private val session = ArrayList<String>() // আগের কমান্ডের সারাংশ (প্রসঙ্গ মনে রাখতে)

    @Volatile
    private var lastEventAt = 0L

    @Volatile
    private var labelMax = 110

    override fun onServiceConnected() {
        instance = this
        FmLog.add("✅ Accessibility সার্ভিস চালু আছে")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        lastEventAt = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun requestStop() {
        stopRequested = true
        queue.clear()
    }

    // ------------------------------------------------------------------
    // নতুন কমান্ড এলে আগের কাজ থামিয়ে নতুনটা শুরু
    // ------------------------------------------------------------------
    fun runCommand(apiKey: String, command: String) {
        val c = command.trim()
        if (c.isEmpty()) return
        val low = c.lowercase()
        if (STOP_WORDS.any { low == it || low.startsWith("$it ") }) {
            requestStop()
            FmLog.add("⏹ থামানো হয়েছে")
            FmLog.fm("ঠিক আছে বস, থামলাম। এরপর কী করব?", speak = true)
            return
        }
        queue.clear()
        queue.add(apiKey to c)
        if (running) stopRequested = true
        startWorkerIfIdle()
    }

    private fun startWorkerIfIdle() {
        synchronized(this) {
            if (running) return
            running = true
        }
        Thread {
            try {
                while (true) {
                    val item = queue.poll() ?: break
                    stopRequested = false
                    try {
                        processCommand(item.first, item.second)
                    } catch (e: Exception) {
                        FmLog.add("❌ ত্রুটি: ${e.message}")
                        FmLog.fm("দুঃখিত বস, একটা সমস্যা হয়েছে। আবার বলবেন?", speak = true)
                    }
                }
            } finally {
                synchronized(this) { running = false }
            }
            if (queue.isNotEmpty()) startWorkerIfIdle()
        }.start()
    }

    // ------------------------------------------------------------------
    // দ্রুত পথ: সহজ কমান্ড Gemini ছাড়াই সঙ্গে সঙ্গে হয়ে যায়
    // ------------------------------------------------------------------
    private fun quickCommand(cmd: String): Boolean {
        val c = cmd.lowercase().trim()
        val words = c.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size > 6) return false
        fun has(vararg k: String) = k.any { c.contains(it) }

        val reply: String? = when {
            has("স্ক্রিনশট", "screenshot") ->
                if (systemAction("screenshot")) "স্ক্রিনশট নিয়েছি" else null
            has("টর্চ", "torch", "flashlight", "ফ্ল্যাশলাইট") -> {
                val off = has("বন্ধ", "অফ", "off", "নিভা")
                if (torch(!off)) (if (off) "টর্চ বন্ধ করেছি" else "টর্চ জ্বালিয়েছি") else null
            }
            has("ভলিউম", "volume") && has("বাড়া", "বেশি", "up") ->
                if (volume("up", 3)) "ভলিউম বাড়িয়েছি" else null
            has("ভলিউম", "volume") && has("কম", "down") ->
                if (volume("down", 3)) "ভলিউম কমিয়েছি" else null
            words.size <= 3 && has("পেছনে", "পিছনে", "back", "ব্যাক") -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                "ঠিক আছে"
            }
            words.size <= 3 && has("হোম", "home") -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                "ঠিক আছে"
            }
            else -> openQuick(c)
        }
        if (reply == null) return false
        FmLog.done("$reply বস। এরপর কী করব?")
        session.add("USER: $cmd | RESULT: $reply")
        return true
    }

    private fun openQuick(c: String): String? {
        if (OPEN_WORDS.none { c.contains(it) }) return null
        var target: String? = null
        for ((bn, en) in ALIASES) {
            if (c.contains(bn)) {
                target = en
                break
            }
        }
        if (target == null) {
            target = installedApps().firstOrNull { it.length >= 3 && c.contains(it.lowercase()) }
        }
        if (target == null) return null
        val label = openAppLabel(target) ?: return null
        settle(700, 4000)
        return "$label খুলেছি,"
    }

    // ------------------------------------------------------------------
    // একটা কমান্ড: স্ক্রিন দেখো -> Gemini কে জিজ্ঞেস করো -> একটা কাজ করো -> আবার
    // ------------------------------------------------------------------
    private fun processCommand(apiKey: String, command: String) {
        FmLog.add("🎯 কমান্ড: $command")
        if (quickCommand(command)) return

        val lowCmd = command.lowercase()
        labelMax = if (ANALYSIS_WORDS.any { lowCmd.contains(it) }) 350 else 110
        val system = buildSystemPrompt(installedApps())
        val history = ArrayList<String>()
        val notes = ArrayList<String>()
        var failStreak = 0
        var prevHash = 0
        var unchangedStreak = 0
        var lastAction = ""

        for (step in 1..MAX_STEPS) {
            if (stopRequested) {
                FmLog.add("⏹ আগের কাজ থামানো হয়েছে")
                session.add("USER: $command | RESULT: থামানো হয়েছে")
                return
            }
            val screen = dumpScreen()
            val h = screen.hashCode()
            if (step > 1 && history.isNotEmpty() && lastAction != "note" && lastAction != "wait") {
                if (h == prevHash) {
                    unchangedStreak++
                    history[history.size - 1] = history.last() + " [screen unchanged]"
                } else {
                    unchangedStreak = 0
                }
            }
            prevHash = h

            val pkg = rootInActiveWindow?.packageName?.toString() ?: "unknown"
            val now = SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
            val prompt = buildString {
                append("CURRENT TIME: ").append(now).append("\n\n")
                append("PREVIOUS COMMANDS IN THIS SESSION (context for words like 'that', 'again', 'same person'):\n")
                if (session.isEmpty()) append("(none)\n")
                session.takeLast(6).forEach { append("- ").append(it).append("\n") }
                append("\nCURRENT USER COMMAND (from speech recognition, may have small errors): ").append(command).append("\n\n")
                append("CURRENT APP PACKAGE: ").append(pkg)
                if (pkg == packageName) append(" (this is FM Assistant's own screen, not the target app)")
                append("\n\nSTEP NUMBER: ").append(step).append(" of max ").append(MAX_STEPS).append("\n")
                append("\nACTIONS DONE SO FAR FOR THIS COMMAND:\n")
                if (history.isEmpty()) append("(none)\n")
                history.takeLast(14).forEach { append("- ").append(it).append("\n") }
                if (unchangedStreak >= 2) {
                    append("\nWARNING: the screen did not change after the last ")
                        .append(unchangedStreak)
                    append(" actions. The list may have ended or the action does nothing. Change approach or finish with done.\n")
                }
                if (notes.isNotEmpty()) {
                    append("\nNOTES YOU COLLECTED SO FAR:\n")
                    notes.takeLast(40).forEach { append("- ").append(it).append("\n") }
                }
                append("\nCURRENT SCREEN ELEMENTS:\n")
                append(if (screen.isBlank()) "(empty or unreadable screen)" else screen)
            }

            val reply = GeminiClient.ask(apiKey, system, prompt)
            val start = reply.indexOf('{')
            val end = reply.lastIndexOf('}')
            if (start < 0 || end < start) {
                FmLog.add("⚠️ উত্তর বুঝতে পারিনি, আবার চেষ্টা...")
                history.add("invalid reply")
                lastAction = "invalid"
                continue
            }
            val j = JSONObject(reply.substring(start, end + 1))
            val action = j.optString("action")
            lastAction = action
            val say = j.optString("say")
            if (say.isNotBlank()) FmLog.fm(say, speak = (step == 1 && action != "done"))

            var note = action
            var ok = true
            when (action) {
                "ignore" -> {
                    FmLog.add("🤷 ইগনোর করলাম (অস্পষ্ট বা ব্যাকগ্রাউন্ড কথা)")
                    return
                }
                "open_app" -> {
                    val name = j.optString("name")
                    ok = openAppLabel(name) != null
                    note = "open_app $name -> ${if (ok) "ok" else "NOT FOUND"}"
                    if (ok) settle(700, 4500)
                }
                "open_url" -> {
                    val url = j.optString("url")
                    ok = launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    note = "open_url $url -> ${if (ok) "ok" else "failed"}"
                    if (ok) settle(800, 4000)
                }
                "search_web" -> {
                    val q = j.optString("query")
                    ok = launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
                    note = "search_web '$q' -> ${if (ok) "ok" else "failed"}"
                    if (ok) settle(800, 4000)
                }
                "whatsapp" -> {
                    var num = j.optString("number").filter { it.isDigit() }
                    if (num.startsWith("01") && num.length == 11) num = "88$num" // বাংলাদেশ
                    val text = j.optString("text")
                    val uri = Uri.parse("https://wa.me/$num?text=" + Uri.encode(text))
                    ok = launch(Intent(Intent.ACTION_VIEW, uri).setPackage("com.whatsapp")) ||
                        launch(Intent(Intent.ACTION_VIEW, uri))
                    note = "whatsapp $num -> ${if (ok) "ok (message is prefilled, now click the send button)" else "failed"}"
                    if (ok) settle(800, 4000)
                }
                "sms" -> {
                    val num = j.optString("number")
                    val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num)))
                        .putExtra("sms_body", j.optString("text"))
                    ok = launch(i)
                    note = "sms $num -> ${if (ok) "ok (message is prefilled, now click the send button)" else "failed"}"
                    if (ok) settle(800, 4000)
                }
                "call" -> {
                    val num = j.optString("number")
                    ok = launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(num))))
                    note = "call(dialer) $num -> ${if (ok) "ok" else "failed"} (now click the green call button)"
                    if (ok) settle(600, 3000)
                }
                "set_alarm" -> {
                    val i = Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, j.optInt("hour", 7))
                        .putExtra(AlarmClock.EXTRA_MINUTES, j.optInt("minute", 0))
                        .putExtra(AlarmClock.EXTRA_MESSAGE, j.optString("label", "FM Assistant"))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    ok = launch(i)
                    note = "set_alarm ${j.optInt("hour")}:${j.optInt("minute")} -> ${if (ok) "ok" else "failed"}"
                    Thread.sleep(600)
                }
                "set_timer" -> {
                    val i = Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, j.optInt("seconds", 60))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    ok = launch(i)
                    note = "set_timer ${j.optInt("seconds")}s -> ${if (ok) "ok" else "failed"}"
                    Thread.sleep(600)
                }
                "torch" -> {
                    val on = j.optBoolean("on", true)
                    ok = torch(on)
                    note = "torch ${if (on) "on" else "off"} -> ${if (ok) "ok" else "failed"}"
                }
                "volume" -> {
                    ok = volume(j.optString("direction", "up"), j.optInt("times", 3))
                    note = "volume ${j.optString("direction")} -> ${if (ok) "ok" else "failed"}"
                }
                "settings" -> {
                    ok = openSettings(j.optString("page", "main"))
                    note = "settings ${j.optString("page")} -> ${if (ok) "ok" else "failed"}"
                    if (ok) settle(600, 3000)
                }
                "system" -> {
                    val what = j.optString("what")
                    ok = systemAction(what)
                    note = "system $what -> ${if (ok) "ok" else "failed"}"
                    settle(300, 1500)
                }
                "click" -> {
                    val id = j.optInt("id", -1)
                    ok = clickNode(id, false)
                    note = "click $id -> ${if (ok) "ok" else "failed"}"
                    settle(250, 1800)
                }
                "long_click" -> {
                    val id = j.optInt("id", -1)
                    ok = clickNode(id, true)
                    note = "long_click $id -> ${if (ok) "ok" else "failed"}"
                    settle(300, 1800)
                }
                "type" -> {
                    val id = j.optInt("id", -1)
                    val text = j.optString("text")
                    ok = typeInto(id, text)
                    note = "type $id '$text' -> ${if (ok) "ok" else "failed"}"
                    Thread.sleep(250)
                }
                "scroll" -> {
                    val dir = j.optString("direction", "down")
                    ok = scrollScreen(dir)
                    note = "scroll $dir -> ${if (ok) "ok" else "failed"}"
                    settle(250, 1200)
                }
                "swipe" -> {
                    val dir = j.optString("direction", "left")
                    ok = swipe(dir)
                    note = "swipe $dir -> ${if (ok) "ok" else "failed"}"
                    settle(250, 1500)
                }
                "back" -> {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    settle(300, 1500)
                }
                "home" -> {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    settle(300, 1500)
                }
                "wait" -> {
                    val s = j.optInt("seconds", 2).coerceIn(1, 10)
                    Thread.sleep(s * 1000L)
                    note = "wait $s"
                }
                "note" -> {
                    val t = j.optString("text")
                    if (t.isNotBlank()) notes.add(t)
                    FmLog.add("📝 $t")
                    note = "note saved"
                }
                "done" -> {
                    var msg = j.optString("message", "কাজ শেষ।")
                    if (!msg.contains("?")) msg += " এরপর কী করব, বস?"
                    val rep = j.optString("report")
                    if (rep.isNotBlank()) {
                        FmLog.lastReport = rep
                        FmLog.add("📊 রিপোর্ট তৈরি হয়েছে (নিচে REPORT বাটন)")
                    }
                    FmLog.done(msg)
                    session.add("USER: $command | RESULT: $msg")
                    return
                }
                else -> {
                    ok = false
                    note = "unknown action '$action'"
                }
            }

            if (ok) failStreak = 0 else failStreak++
            if (failStreak >= 3) {
                note += " [WARNING: $failStreak failures in a row. Change approach, or finish with done and explain.]"
            }
            if (action != "note") FmLog.add("▶ ধাপ $step: $note")
            history.add(note)
        }
        if (!stopRequested) {
            FmLog.fm("বস, অনেক ধাপ হয়ে গেছে, তাই এখানেই থামলাম। এরপর কী করব?", speak = true)
        }
        session.add("USER: $command | RESULT: ধাপ সীমা শেষ")
    }

    private fun buildSystemPrompt(apps: List<String>): String = """
You are FM, a cute, warm, cheerful female assistant who operates the user's Android phone through accessibility actions.
Always call the user "বস" (Boss). The user talks to you by voice with the microphone always on, in Bangla, English or Banglish (a mix is normal), and commands arrive one after another while the user may be inside any app.
Your "say" and "message" texts are spoken aloud by a text-to-speech voice: write natural, smooth, conversational Bangla in short sentences, friendly and a little playful. No emojis, no markdown, no URLs, no element ids in spoken text.
When you finish ("done"), the "message" must briefly say what you did and then ask what to do next, for example "হয়ে গেছে বস। এরপর কী করব?".

Each turn you get the time, previous commands (context), the current command, actions already done (with a note when the screen did not change), notes you collected, and a numbered list of the current screen's elements.
Reply with ONE JSON object only, choosing exactly one action:

{"action":"open_app","name":"<exact app label from the installed list>","say":"<optional short Bangla line>"}
{"action":"open_url","url":"https://..."}
{"action":"search_web","query":"..."}
{"action":"whatsapp","number":"<phone number with country code, digits only>","text":"<message>"}   (opens the chat with the message prefilled; then click send)
{"action":"sms","number":"...","text":"<message>"}   (opens the composer prefilled; then click send)
{"action":"call","number":"..."}            (opens the dialer; then click the call button)
{"action":"set_alarm","hour":7,"minute":30,"label":"..."}   (24h clock)
{"action":"set_timer","seconds":300}
{"action":"torch","on":true}
{"action":"volume","direction":"up|down|mute","times":3}
{"action":"settings","page":"wifi|bluetooth|display|sound|battery|apps|location|storage|airplane|accessibility|main"}
{"action":"system","what":"notifications|quick_settings|recents|screenshot|lock|power"}
{"action":"click","id":<element id>}
{"action":"long_click","id":<element id>}
{"action":"type","id":<editable element id>,"text":"<text to type>"}
{"action":"scroll","direction":"down|up"}      (down = see content further down the page)
{"action":"swipe","direction":"left|right|up|down"}   (finger direction; for stories, carousels, video seek)
{"action":"back"}  {"action":"home"}
{"action":"wait","seconds":2}
{"action":"note","text":"<a fact you want to remember for later steps>"}
{"action":"ignore"}
{"action":"done","message":"<1-2 short spoken Bangla sentences ending with a question about what to do next>","report":"<optional longer Bangla write-up, only for analysis tasks>"}

General rules:
- Take one small step at a time and look at the new screen before the next step. Be fast: do not waste steps.
- Use element ids exactly as listed. Ids change every turn.
- Prefer direct actions (whatsapp, sms, open_url, search_web, set_alarm, set_timer, torch, volume, settings, system) over clicking through screens when they fit.
- The user may already be inside the right app. If the current screen already belongs to the app needed, continue there instead of reopening it.
- If the current screen is FM Assistant's own screen, ignore it and use open_app or home as needed.
- Voice recognition can have small mistakes in names and numbers; choose the closest match.
- If the command looks like accidental background talk, a TV, someone else speaking, or is too unclear to act on, reply {"action":"ignore"}. If it is probably meant for you but unclear, use done and ask the user kindly to repeat.
- If the user says things like "বের হও", "বেরিয়ে যাও", "exit", "close this", press back or home.
- If an action fails twice, or the screen does not change, try a different approach instead of repeating it. If it keeps failing, finish with done and explain kindly.
- If the command is just chatting or a question you can answer, reply with done immediately and answer warmly in "message".
- Put "say" only on the first step (a short cute acknowledgement like "ঠিক আছে বস") or when something important happens. Otherwise leave it out.
- Never enter passwords, payment details or OTPs, never send money, never delete accounts or data. If needed, finish with done and ask the user to do it.
- Do not like, comment, post or send messages unless the user asked for that.

Typing: type exactly in the language and script the user asks for: Bangla script, English, or Banglish (Bangla words written in English letters). If the user dictates a message in Bangla speech without saying otherwise, type it in Bangla script. If they say "Banglish e likho" or similar, type Bangla words in Latin letters. Keep the user's wording; do not translate unless asked. For Bangladesh phone numbers starting with 0, the whatsapp action adds the country code itself.

Scrolling and reading feeds (Facebook and similar): only use scroll and note while reading. Do not click posts, videos, reactions, links or ads while only scrolling or analyzing. If the screen does not change after scrolling, the end has been reached.

Editing photos or videos on the phone: open the gallery or the editing app the user names (for example the gallery editor, CapCut, InShot), then do simple edits (trim, crop, rotate, brightness, filter, text, music) by clicking the visible tools step by step. Save or export when finished.

Analyzing the user's own Facebook posts: open Facebook, open the user's own profile (menu or profile picture, then the profile name), and scroll through their posts. For each post, use "note" to record a short gist, date, and the reaction, comment and share counts if visible. Continue until you have about 8 to 10 posts or there are no more. Then finish with done: "message" is a short spoken summary ending with a question, and "report" is a clear Bangla analysis (which posts got the most and least engagement, what content works, and 3 practical suggestions).

Installed apps (use these exact labels for open_app):
${apps.joinToString(", ")}
""".trimIndent()

    // ------------------------------------------------------------------
    // স্ক্রিন পড়া
    // ------------------------------------------------------------------
    private fun dumpScreen(): String {
        nodes.clear()
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        walk(root, sb, 0)
        return sb.toString()
    }

    private fun walk(node: AccessibilityNodeInfo, sb: StringBuilder, depth: Int) {
        if (nodes.size >= 130 || depth > 40) return
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else ""
            val label = listOf(text, desc, hint).firstOrNull { it.isNotBlank() }.orEmpty()
            val interesting = label.isNotBlank() || node.isClickable || node.isEditable || node.isScrollable
            if (interesting) {
                val id = nodes.size
                nodes.add(node)
                val flags = buildList {
                    if (node.isClickable) add("clickable")
                    if (node.isEditable) add("input")
                    if (node.isScrollable) add("scrollable")
                    if (node.isChecked) add("checked")
                }.joinToString(",")
                val shortClass = node.className?.toString()?.substringAfterLast('.').orEmpty()
                sb.append("[").append(id).append("] ").append(shortClass)
                if (label.isNotBlank()) sb.append(" \"").append(label.take(labelMax).replace("\n", " ")).append("\"")
                if (flags.isNotEmpty()) sb.append(" (").append(flags).append(")")
                sb.append("\n")
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            walk(child, sb, depth + 1)
        }
    }

    /** স্ক্রিনে নতুন পরিবর্তন থামা পর্যন্ত অপেক্ষা (ইভেন্ট দেখে; ঠিক যতটুকু দরকার) */
    private fun settle(baseMs: Long, maxMs: Long) {
        val startAt = SystemClock.uptimeMillis()
        Thread.sleep(baseMs)
        while (!stopRequested) {
            val now = SystemClock.uptimeMillis()
            if (now - lastEventAt > 300) break
            if (now - startAt > maxMs) break
            Thread.sleep(60)
        }
    }

    // ------------------------------------------------------------------
    // অ্যাকশন
    // ------------------------------------------------------------------
    private fun installedApps(): List<String> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.loadLabel(pm).toString() }
            .distinct()
            .sorted()
            .take(150)
    }

    private fun launch(i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
        true
    } catch (e: Exception) {
        false
    }

    /** অ্যাপ খুলে তার আসল নাম ফেরত দেয়; না পেলে null */
    private fun openAppLabel(name: String): String? {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
        val target = name.trim().lowercase()
        if (target.isEmpty()) return null
        val match = list.firstOrNull { it.loadLabel(pm).toString().lowercase() == target }
            ?: list.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(target) }
            ?: return null
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            startActivity(launch)
            match.loadLabel(pm).toString()
        } catch (e: Exception) {
            null
        }
    }

    private fun clickNode(id: Int, long: Boolean): Boolean {
        val node = nodes.getOrNull(id) ?: return false
        val act = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var n: AccessibilityNodeInfo? = node
        var hops = 0
        while (n != null && hops < 6) {
            if ((if (long) n.isLongClickable else n.isClickable) && n.performAction(act)) return true
            n = n.parent
            hops++
        }
        // ব্যাকআপ: স্ক্রিনে সরাসরি ট্যাপ/লং-প্রেস
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return false
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, if (long) 700 else 80))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    /** বাংলা, ইংরেজি, বাংলিশ সব লেখা টাইপ করে; সরাসরি না হলে ক্লিপবোর্ড পেস্ট */
    private fun typeInto(id: Int, text: String): Boolean {
        val node = nodes.getOrNull(id) ?: return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("fm", text))
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (e: Exception) {
            false
        }
    }

    /** সবচেয়ে বড় স্ক্রলযোগ্য অংশ স্ক্রল করে; না হলে নরম সোয়াইপ */
    private fun scrollScreen(direction: String): Boolean {
        if (direction == "left" || direction == "right") return swipe(direction)
        val best = nodes.filter { it.isScrollable }.maxByOrNull {
            val r = Rect()
            it.getBoundsInScreen(r)
            r.width().toLong() * r.height().toLong()
        }
        if (best != null) {
            val act = if (direction == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            if (best.performAction(act)) return true
        }
        return swipe(if (direction == "up") "up" else "down")
    }

    private fun swipe(direction: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        // direction = আঙুল যেদিকে যায়; "down" মানে কনটেন্ট নিচে দেখতে আঙুল ওপরে টানা
        val p = when (direction) {
            "down" -> floatArrayOf(w * 0.5f, h * 0.70f, w * 0.5f, h * 0.38f)
            "up" -> floatArrayOf(w * 0.5f, h * 0.38f, w * 0.5f, h * 0.70f)
            "left" -> floatArrayOf(w * 0.80f, h / 2, w * 0.20f, h / 2)
            "right" -> floatArrayOf(w * 0.20f, h / 2, w * 0.80f, h / 2)
            else -> return false
        }
        val path = Path().apply {
            moveTo(p[0], p[1])
            lineTo(p[2], p[3])
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 420))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun torch(on: Boolean): Boolean = try {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (id == null) false else {
            cm.setTorchMode(id, on)
            true
        }
    } catch (e: Exception) {
        false
    }

    private fun volume(direction: String, times: Int): Boolean = try {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val d = when (direction) {
            "up" -> AudioManager.ADJUST_RAISE
            "down" -> AudioManager.ADJUST_LOWER
            "mute" -> AudioManager.ADJUST_MUTE
            else -> AudioManager.ADJUST_SAME
        }
        repeat(times.coerceIn(1, 15)) {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, d, AudioManager.FLAG_SHOW_UI)
        }
        true
    } catch (e: Exception) {
        false
    }

    private fun openSettings(page: String): Boolean {
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return launch(Intent(action))
    }

    private fun systemAction(what: String): Boolean = when (what) {
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "power" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        "screenshot" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
        "lock" -> if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false
        else -> false
    }
}
