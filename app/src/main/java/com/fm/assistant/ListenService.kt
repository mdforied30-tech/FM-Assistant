package com.fm.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * মাইক অন থাকলে এই সার্ভিস একটানা শোনে (কোনো অন-অফ বা বিপ নেই)।
 * কণ্ঠ ধরা পড়লে অডিও কেটে Gemini দিয়ে লেখায় রূপ দেয় (বাংলা/ইংরেজি/বাংলিশ),
 * তারপর কমান্ড হিসেবে পাঠায়। উত্তর দেয় মিষ্টি মেয়েলি কণ্ঠে।
 * কথা বলার সময় রেকর্ডিং বাদ যায়, যাতে নিজের কণ্ঠ নিজে না শোনে।
 */
class ListenService : Service() {

    companion object {
        @Volatile
        var active = false

        private const val ACTION_STOP = "com.fm.assistant.STOP_MIC"
        private const val CHANNEL = "fm_mic"
        private const val NOTIF_ID = 7
        private const val SAMPLE_RATE = 16000

        fun start(ctx: Context) {
            val i = Intent(ctx, ListenService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ListenService::class.java))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var captureThread: Thread? = null
    private var sttPool: ExecutorService? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var speaking = false

    @Volatile
    private var mutedUntil = 0L

    // এই সার্ভিস-অবজেক্ট বেঁচে আছে কি না (মাইক অফ/অন দ্রুত করলে পুরনো থ্রেড যেন আটকে না থাকে)
    @Volatile
    private var alive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        alive = true
        initTts()
        FmLog.speaker = { text -> speak(text) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startFg()
        if (!active) {
            active = true
            sttPool = Executors.newSingleThreadExecutor()
            FmLog.add("🎤 মাইক চালু। এখন যেকোনো অ্যাপে গিয়েও বলতে পারেন")
            captureThread = Thread { captureLoop() }.also {
                it.isDaemon = true
                it.start()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        alive = false
        active = false
        FmLog.speaker = null
        FmLog.level = 0f
        handler.removeCallbacksAndMessages(null)
        sttPool?.shutdownNow()
        tts?.stop()
        tts?.shutdown()
        tts = null
        FmLog.add("🎤 মাইক বন্ধ")
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // ভয়েস রিপ্লাই (মিষ্টি মেয়েলি কণ্ঠ)
    // ------------------------------------------------------------------
    // ডিফল্ট ইঞ্জিন (যেমন Samsung) এ বাংলা নেই, তাই আগে Google ইঞ্জিন চেষ্টা করে
    private fun initTts(engine: String? = "com.google.android.tts") {
        val listener = TextToSpeech.OnInitListener { status ->
            val t = tts
            if (status != TextToSpeech.SUCCESS || t == null) {
                if (engine != null) {
                    handler.post {
                        tts?.shutdown()
                        initTts(null)
                    }
                } else {
                    FmLog.add("⚠️ ভয়েস রিপ্লাই চালু করা যায়নি")
                }
                return@OnInitListener
            }
            var r = t.setLanguage(Locale("bn", "BD"))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                r = t.setLanguage(Locale("bn", "IN"))
            }
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                if (engine != null) {
                    FmLog.add("⚠️ Google ইঞ্জিনে বাংলা ভয়েস নেই। Settings → Text-to-speech → Google → ⚙ → Install voice data → Bengali")
                } else {
                    FmLog.add("⚠️ এই ইঞ্জিনে বাংলা নেই। Google Speech Services ইনস্টল করে Bengali ভয়েস নিন")
                }
                return@OnInitListener
            }
            t.setPitch(1.25f)
            t.setSpeechRate(1.0f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    mutedUntil = SystemClock.uptimeMillis() + 600
                    speaking = false
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mutedUntil = SystemClock.uptimeMillis() + 600
                    speaking = false
                }
            })
            ttsReady = true
        }
        tts = if (engine != null) TextToSpeech(this, listener, engine) else TextToSpeech(this, listener)
    }

    private fun speak(raw: String) {
        val voiceOn = getSharedPreferences("fm", Context.MODE_PRIVATE).getBoolean("tts", true)
        if (!voiceOn || !ttsReady) return
        val clean = raw.replace(Regex("[\\p{So}\\p{Cn}\\uFE0F]"), "").trim()
        if (clean.isEmpty()) return
        handler.post {
            speaking = true
            tts?.speak(clean.take(450), TextToSpeech.QUEUE_FLUSH, null, "fm" + System.nanoTime())
            // নিরাপত্তা: কোনো কারণে শেষ সংকেত না এলে ২০ সেকেন্ড পরে আবার শোনা শুরু
            handler.postDelayed({
                if (speaking) {
                    speaking = false
                    mutedUntil = SystemClock.uptimeMillis() + 300
                }
            }, 20000)
        }
    }

    // ------------------------------------------------------------------
    // নোটিফিকেশন
    // ------------------------------------------------------------------
    @Suppress("DEPRECATION")
    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "FM Assistant মাইক", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, ListenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
        else Notification.Builder(this)
        val n = builder
            .setContentTitle("FM Assistant শুনছে")
            .setContentText("মাইক বন্ধ করতে ডানের বাটন চাপুন")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openPi)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "মাইক বন্ধ", stopPi)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    // ------------------------------------------------------------------
    // একটানা শোনা: কণ্ঠ ধরো -> বাক্য শেষ হলে কাটো -> লেখায় রূপ দাও
    // ------------------------------------------------------------------
    private fun captureLoop() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            FmLog.add("❌ মাইক শুরু করা যায়নি")
            handler.post { stopSelf() }
            return
        }
        // পুরনো রেকর্ডার ছাড়তে একটু সময় লাগতে পারে, তাই কয়েকবার চেষ্টা
        var made: AudioRecord? = null
        for (attempt in 0 until 6) {
            if (!alive) return
            try {
                val r = AudioRecord(
                    MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, SAMPLE_RATE * 2)
                )
                if (r.state == AudioRecord.STATE_INITIALIZED) {
                    made = r
                    break
                }
                r.release()
            } catch (e: Exception) {
                // আবার চেষ্টা
            }
            Thread.sleep(400)
        }
        val rec = made
        if (rec == null) {
            FmLog.add("❌ মাইক চালু হয়নি (অনুমতি নেই, বা অন্য অ্যাপ মাইক ব্যবহার করছে)")
            handler.post { stopSelf() }
            return
        }

        val frame = ShortArray(320) // ২০ মিলিসেকেন্ড
        val preroll = ArrayDeque<ShortArray>()
        val pcm = ByteArrayOutputStream()
        var inSpeech = false
        var speechFrames = 0
        var voicedFrames = 0
        var lastVoiceAt = 0L
        var startedAt = 0L
        var noise = 120.0
        val bootAt = SystemClock.uptimeMillis()
        var bootReported = false
        var peakSinceReport = 0.0

        fun writeFrame(f: ShortArray, n: Int) {
            for (i in 0 until n) {
                val v = f[i].toInt()
                pcm.write(v and 0xFF)
                pcm.write((v shr 8) and 0xFF)
            }
        }

        try {
            rec.startRecording()
            while (alive) {
                val n = rec.read(frame, 0, frame.size)
                if (n <= 0) {
                    Thread.sleep(10)
                    continue
                }
                val now = SystemClock.uptimeMillis()

                // নিজে কথা বলার সময় (বা ঠিক পরে) রেকর্ডিং বাদ
                if (speaking || now < mutedUntil) {
                    inSpeech = false
                    speechFrames = 0
                    voicedFrames = 0
                    pcm.reset()
                    preroll.clear()
                    FmLog.level = 0f
                    continue
                }

                var sum = 0.0
                for (i in 0 until n) {
                    val v = frame[i].toDouble()
                    sum += v * v
                }
                val rms = Math.sqrt(sum / n)
                // আশপাশের শব্দের ওপর ভিত্তি করে সংবেদনশীলতা নিজে ঠিক হয় (কম শব্দ = সহজে ধরে)
                val threshold = maxOf(noise * 2.5 + 80.0, 220.0)
                val voiced = rms > threshold
                FmLog.level = (rms / 4000.0).coerceIn(0.0, 1.0).toFloat()
                if (rms > peakSinceReport) peakSinceReport = rms

                // শুরুর ৪ সেকেন্ড পর একবার মাইকের অবস্থা জানায় (সমস্যা ধরতে সুবিধা)
                if (!bootReported && now - bootAt > 4000) {
                    bootReported = true
                    FmLog.add(
                        "🎚 মাইক ঠিক আছে: আশপাশের শব্দ ${noise.toInt()}, সর্বোচ্চ ${peakSinceReport.toInt()}, " +
                            "ধরার সীমা ${threshold.toInt()}। এবার কথা বলুন"
                    )
                }

                if (!inSpeech) {
                    // শব্দ কমলে দ্রুত নামে, বাড়লে ধীরে ওঠে
                    noise = (if (rms < noise) noise * 0.8 + rms * 0.2 else noise * 0.995 + rms * 0.005)
                        .coerceIn(40.0, 1200.0)
                    preroll.addLast(frame.copyOf(n))
                    while (preroll.size > 15) preroll.removeFirst()
                    if (voiced) speechFrames++ else speechFrames = 0
                    if (speechFrames >= 3) {
                        inSpeech = true
                        pcm.reset()
                        for (f in preroll) writeFrame(f, f.size)
                        preroll.clear()
                        lastVoiceAt = now
                        startedAt = now
                        voicedFrames = speechFrames
                    }
                } else {
                    writeFrame(frame, n)
                    if (voiced) {
                        lastVoiceAt = now
                        voicedFrames++
                    }
                    val silence = now - lastVoiceAt
                    val length = now - startedAt
                    // ১.২ সেকেন্ড চুপ থাকলে বাক্য শেষ (মাঝপথে কেটে যাবে না)
                    if (silence > 1200 || length > 20000) {
                        inSpeech = false
                        speechFrames = 0
                        if (voicedFrames >= 10) {
                            FmLog.add("🎙 কথা ধরেছি (" + "%.1f".format(pcm.size() / 32000.0) + " সেকেন্ড), বুঝছি...")
                            submit(pcm.toByteArray())
                        }
                        pcm.reset()
                        voicedFrames = 0
                    }
                }
            }
        } catch (e: InterruptedException) {
            // বন্ধ
        } catch (e: Exception) {
            FmLog.add("❌ মাইক ত্রুটি: ${e.message}")
        } finally {
            try {
                rec.stop()
            } catch (e: Exception) {
            }
            rec.release()
            FmLog.level = 0f
        }
    }

    private fun submit(pcm: ByteArray) {
        val pool = sttPool ?: return
        val key = getSharedPreferences("fm", Context.MODE_PRIVATE).getString("key", "").orEmpty()
        if (key.isBlank()) {
            FmLog.add("❌ Gemini API Key দেওয়া নেই (ওপরে API বাটন)")
            return
        }
        try {
            pool.execute {
                try {
                    val text = GeminiClient.transcribe(key, toWav(pcm))
                    val low = text.lowercase()
                    if (text.length < 2 || low.contains("[none]")) {
                        FmLog.add("🎙 স্পষ্ট কথা পাইনি (শুধু শব্দ ছিল), ইগনোর")
                        return@execute
                    }
                    handle(text)
                } catch (e: Exception) {
                    FmLog.add("❌ কথা বুঝতে সমস্যা: ${e.message}")
                }
            }
        } catch (e: Exception) {
            // পুল বন্ধ
        }
    }

    private fun toWav(pcm: ByteArray): ByteArray {
        val total = pcm.size + 36
        val rate = SAMPLE_RATE
        val header = ByteArray(44)
        fun put(off: Int, v: Int, bytes: Int) {
            for (i in 0 until bytes) header[off + i] = ((v shr (8 * i)) and 0xFF).toByte()
        }
        "RIFF".toByteArray().copyInto(header, 0)
        put(4, total, 4)
        "WAVEfmt ".toByteArray().copyInto(header, 8)
        put(16, 16, 4)       // fmt চাঙ্ক সাইজ
        put(20, 1, 2)        // PCM
        put(22, 1, 2)        // মনো
        put(24, rate, 4)
        put(28, rate * 2, 4) // byte rate
        put(32, 2, 2)        // block align
        put(34, 16, 2)       // bits
        "data".toByteArray().copyInto(header, 36)
        put(40, pcm.size, 4)
        return header + pcm
    }

    private fun handle(said: String) {
        FmLog.you(said)
        val key = getSharedPreferences("fm", Context.MODE_PRIVATE).getString("key", "").orEmpty()
        val svc = AssistantAccessibilityService.instance
        when {
            key.isBlank() -> FmLog.add("❌ Gemini API Key দেওয়া নেই (ওপরে API বাটন)")
            svc == null -> FmLog.add("❌ Accessibility বন্ধ আছে")
            else -> svc.runCommand(key, said)
        }
    }
}
