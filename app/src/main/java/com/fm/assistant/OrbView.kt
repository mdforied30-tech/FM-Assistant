package com.fm.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator

/** মাঝখানের নিয়ন অর্ব: মাইক অন থাকলে সবুজ ও স্পন্দিত হয় */
class OrbView(context: Context) : View(context) {

    var listening: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private var t = 0f
    private val rect = RectF()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 4000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            t = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f * 0.92f
        val main = if (listening) Color.parseColor("#34D399") else Color.parseColor("#22D3EE")

        // বাইরের আভা
        p.reset()
        p.isAntiAlias = true
        p.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(
                Color.argb(if (listening) 110 else 70, Color.red(main), Color.green(main), Color.blue(main)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r, p)
        p.shader = null

        // স্থির রিং
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = main
        p.alpha = 120
        c.drawCircle(cx, cy, r * 0.86f, p)
        p.alpha = 70
        c.drawCircle(cx, cy, r * 0.62f, p)

        // ঘুরন্ত বাইরের আর্ক
        p.strokeWidth = 7f
        p.strokeCap = Paint.Cap.ROUND
        p.color = main
        p.alpha = 230
        rect.set(cx - r * 0.93f, cy - r * 0.93f, cx + r * 0.93f, cy + r * 0.93f)
        c.save()
        c.rotate(t * 360f, cx, cy)
        for (i in 0 until 3) c.drawArc(rect, i * 120f, 50f, false, p)
        c.restore()

        // উল্টো দিকে ঘুরন্ত ভেতরের আর্ক
        p.strokeWidth = 5f
        p.alpha = 160
        rect.set(cx - r * 0.74f, cy - r * 0.74f, cx + r * 0.74f, cy + r * 0.74f)
        c.save()
        c.rotate(-t * 540f, cx, cy)
        for (i in 0 until 2) c.drawArc(rect, i * 180f, 70f, false, p)
        c.restore()

        // শোনার সময় স্পন্দন
        if (listening) {
            val k = (t * 3f) % 1f
            p.strokeWidth = 4f
            p.color = main
            p.alpha = ((1f - k) * 160).toInt()
            c.drawCircle(cx, cy, r * (0.45f + 0.4f * k), p)
            // কণ্ঠের জোর অনুযায়ী উজ্জ্বল রিং (মাইক যে সত্যি শুনছে তার প্রমাণ)
            val lv = FmLog.level
            p.strokeWidth = 6f
            p.color = main
            p.alpha = (80 + 175 * lv).toInt().coerceIn(0, 255)
            c.drawCircle(cx, cy, r * (0.50f + 0.30f * lv), p)
        }

        // কোর
        p.style = Paint.Style.FILL
        p.color = main
        p.alpha = 255
        p.shader = RadialGradient(
            cx - r * 0.1f, cy - r * 0.12f, r * 0.5f,
            intArrayOf(Color.parseColor("#E0FBFC"), main, Color.parseColor("#06283D")),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r * 0.46f, p)
        p.shader = null

        // লেখা
        p.color = Color.WHITE
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD
        p.textSize = r * 0.26f
        c.drawText("FM", cx, cy + r * 0.09f, p)
        p.textSize = r * 0.085f
        p.alpha = 210
        c.drawText(if (listening) "LISTENING" else "TAP TO START", cx, cy + r * 0.30f, p)
    }
}
