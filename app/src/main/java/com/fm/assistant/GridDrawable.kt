package com.fm.assistant

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** গাঢ় নীল গ্রেডিয়েন্ট ব্যাকগ্রাউন্ডের ওপর নিয়ন গ্রিড */
class GridDrawable(private val step: Float) : Drawable() {

    private val bg = Paint()
    private val line = Paint().apply {
        color = Color.parseColor("#1822D3EE")
        strokeWidth = 2f
    }

    override fun draw(c: Canvas) {
        val b = bounds
        bg.shader = LinearGradient(
            0f, 0f, 0f, b.height().toFloat(),
            Color.parseColor("#06101E"), Color.parseColor("#0A2342"), Shader.TileMode.CLAMP
        )
        c.drawRect(b, bg)
        var x = b.left.toFloat()
        while (x <= b.right) {
            c.drawLine(x, b.top.toFloat(), x, b.bottom.toFloat(), line)
            x += step
        }
        var y = b.top.toFloat()
        while (y <= b.bottom) {
            c.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, line)
            y += step
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
