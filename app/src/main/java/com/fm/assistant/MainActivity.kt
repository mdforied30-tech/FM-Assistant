package com.fm.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val CYAN = Color.parseColor("#22D3EE")
    private val GREEN = Color.parseColor("#34D399")
    private val RED = Color.parseColor("#F87171")
    private val TEXT = Color.parseColor("#CBD5E1")

    private lateinit var voiceChip: TextView
    private lateinit var orb: OrbView
    private lateinit var statusView: TextView
    private lateinit var youView: TextView
    private lateinit var fmView: TextView
    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var micBtn: TextView
    private lateinit var input: EditText

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun prefs() = getSharedPreferences("fm", MODE_PRIVATE)

    private fun neon(fill: Int, stroke: Int, radius: Int = 14, width: Int = 1) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(width), stroke)
        }

    private fun chip(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(color)
        textSize = 12f
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = neon(Color.parseColor("#33000000"), color, 10, 1)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(6) }
    }

    private fun bigButton(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(color)
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(14), dp(8), dp(14))
        background = neon(Color.parseColor("#33000000"), color, 12, 2)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { leftMargin = dp(5); rightMargin = dp(5) }
    }

    private fun card(title: String, weight: Float = 0f): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = neon(Color.parseColor("#CC0A1A30"), Color.parseColor("#5522D3EE"), 14, 1)
        layoutParams = if (weight > 0f)
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, weight)
                .apply { topMargin = dp(8) }
        else
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) }
        addView(TextView(context).apply {
            text = title
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#7DD3FC"))
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#06101E")
        window.navigationBarColor = Color.parseColor("#0A2342")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GridDrawable(dp(28).toFloat())
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

        // ওপরের বার: নাম + API (একপাশে)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "◈ FM ASSISTANT"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(CYAN)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        voiceChip = chip("🔊", GREEN) { toggleVoice() }
        top.addView(voiceChip)
        top.addView(chip("API", GREEN) { showKeyDialog() })
        root.addView(top)

        // স্ট্যাটাস + সেটআপ চিপ
        val st = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        statusView = TextView(this).apply {
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        st.addView(statusView)
        st.addView(chip("SETUP", CYAN) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        st.addView(chip("ALLOW", CYAN) {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            i.data = Uri.parse("package:$packageName")
            startActivity(i)
        })
        root.addView(st)

        // ট্রান্সক্রিপ্ট
        val tCard = card("TRANSCRIPT")
        youView = TextView(this).apply { textSize = 14f; setTextColor(Color.WHITE); setPadding(0, dp(6), 0, 0) }
        fmView = TextView(this).apply {
            textSize = 14f
            setTextColor(CYAN)
            setPadding(0, dp(4), 0, 0)
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        tCard.addView(youView)
        tCard.addView(fmView)
        root.addView(tCard)

        // অর্ব
        orb = OrbView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210))
                .apply { topMargin = dp(6) }
            setOnClickListener { toggleMic() }
        }
        root.addView(orb)

        // STOP + MIC
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(bigButton("● STOP AI", RED) {
            AssistantAccessibilityService.instance?.requestStop()
            FmLog.add("⏹ থামানো হয়েছে")
        })
        micBtn = bigButton("🎤 MIC OFF", CYAN) { toggleMic() }
        row.addView(micBtn)
        root.addView(row)

        // অ্যাক্টিভিটি লগ
        val lCard = card("ACTIVITY", 1f)
        logView = TextView(this).apply { textSize = 12f; setTextColor(TEXT) }
        logScroll = ScrollView(this).apply {
            addView(logView)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        lCard.addView(logScroll)
        root.addView(lCard)

        // লিখে কমান্ড
        val inRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        input = EditText(this).apply {
            hint = "লিখে কমান্ড দিন..."
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        inRow.addView(input)
        inRow.addView(chip("REPORT", CYAN) { showReport() })
        inRow.addView(chip("▶", GREEN) { sendTyped() })
        root.addView(inRow)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        FmLog.listener = { all ->
            runOnUiThread {
                logView.text = all
                refresh()
                logScroll.post { logScroll.fullScroll(ScrollView.FOCUS_DOWN) }
            }
        }
        logView.text = FmLog.text()
        refresh()
    }

    override fun onPause() {
        FmLog.listener = null
        super.onPause()
    }

    private fun refresh() {
        val on = ListenService.active
        orb.listening = on
        micBtn.text = if (on) "🎤 MIC ON" else "🎤 MIC OFF"
        val c = if (on) GREEN else CYAN
        micBtn.setTextColor(c)
        micBtn.background = neon(Color.parseColor("#33000000"), c, 12, 2)

        voiceChip.text = if (voiceOn()) "🔊" else "🔇"
        youView.text = "YOU   " + FmLog.lastYou.ifBlank { "—" }
        fmView.text = "FM    " + FmLog.lastFm.ifBlank { "—" }

        if (isServiceEnabled()) {
            statusView.text = "● Accessibility চালু"
            statusView.setTextColor(GREEN)
        } else {
            statusView.text = "● Accessibility বন্ধ"
            statusView.setTextColor(RED)
        }
    }

    private fun isServiceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains("$packageName/")
    }

    private fun showKeyDialog() {
        val et = EditText(this).apply {
            hint = "Gemini API Key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs().getString("key", ""))
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        AlertDialog.Builder(this)
            .setTitle("Gemini API Key")
            .setView(et)
            .setPositiveButton("Save") { _, _ ->
                prefs().edit().putString("key", et.text.toString().trim()).apply()
                Toast.makeText(this, "সেভ হয়েছে", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun hasKey() = prefs().getString("key", "").orEmpty().isNotBlank()

    private fun voiceOn() = prefs().getBoolean("tts", true)

    private fun toggleVoice() {
        prefs().edit().putBoolean("tts", !voiceOn()).apply()
        refresh()
        Toast.makeText(
            this, if (voiceOn()) "ভয়েস রিপ্লাই চালু" else "ভয়েস রিপ্লাই বন্ধ", Toast.LENGTH_SHORT
        ).show()
    }

    private fun showReport() {
        val report = FmLog.lastReport
        val tv = TextView(this).apply {
            text = if (report.isBlank()) "এখনো কোনো রিপোর্ট নেই। যেমন বলুন: আমার ফেসবুক পোস্টগুলো অ্যানালাইসিস করো।" else report
            textSize = 15f
            setTextIsSelectable(true)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        val sv = ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this)
            .setTitle("📊 Report")
            .setView(sv)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun toggleMic() {
        if (ListenService.active) {
            ListenService.stop(this)
            return
        }
        if (!hasKey()) {
            Toast.makeText(this, "আগে API Key দিন", Toast.LENGTH_SHORT).show()
            showKeyDialog()
            return
        }
        if (AssistantAccessibilityService.instance == null) {
            Toast.makeText(this, "আগে Accessibility চালু করুন", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val perms = if (Build.VERSION.SDK_INT >= 33)
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            else arrayOf(Manifest.permission.RECORD_AUDIO)
            requestPermissions(perms, 1)
            return
        }
        ListenService.start(this)
        Toast.makeText(this, "মাইক চালু। এখন অন্য অ্যাপে গিয়েও বলতে পারেন", Toast.LENGTH_LONG).show()
    }

    private fun sendTyped() {
        val cmd = input.text.toString().trim()
        if (cmd.isEmpty()) return
        val svc = AssistantAccessibilityService.instance
        if (!hasKey()) {
            showKeyDialog()
            return
        }
        if (svc == null) {
            Toast.makeText(this, "আগে Accessibility চালু করুন", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        FmLog.you(cmd)
        input.setText("")
        svc.runCommand(prefs().getString("key", "").orEmpty(), cmd)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) toggleMic()
    }
}
