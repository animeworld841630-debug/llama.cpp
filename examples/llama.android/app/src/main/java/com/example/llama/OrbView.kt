package com.example.llama

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class OrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val cyan = 0xFF00E5FF.toInt()

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = cyan
        strokeCap = Paint.Cap.ROUND
    }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = cyan
        strokeWidth = 3f
    }

    private var angle = 0f
    private var energy = 0.25f
    private var pulse = 0f
    private var speaking = false

    private val ticker = object : Runnable {
        override fun run() {
            angle = (angle + 6f) % 1800f
            pulse += 0.24f
            energy = 1f
            invalidate()
            if (speaking) postDelayed(this, 33)
        }
    }

    fun setSpeaking(value: Boolean) {
        speaking = value
        removeCallbacks(ticker)
        if (value) {
            post(ticker)
        } else {
            energy = 0.25f
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val base = minOf(width, height) / 2f * 0.82f
        val breathe = 1f + (if (speaking) sin(pulse) * 0.07f else 0f)
        val r = base * breathe

        corePaint.shader = RadialGradient(
            cx, cy, r * 1.25f,
            intArrayOf(
                (cyan and 0x00FFFFFF) or ((energy * 150).toInt() shl 24),
                (cyan and 0x00FFFFFF)
            ),
            floatArrayOf(0.35f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.25f, corePaint)

        corePaint.shader = RadialGradient(
            cx, cy, r * 0.45f,
            intArrayOf(
                0xFFFFFFFF.toInt(),
                (cyan and 0x00FFFFFF) or ((energy * 255).toInt() shl 24)
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 0.45f, corePaint)
        corePaint.shader = null

        val alpha = (90 + energy * 165).toInt().coerceIn(0, 255)

        ringPaint.alpha = alpha
        ringPaint.strokeWidth = 4f
        canvas.drawCircle(cx, cy, r, ringPaint)

        ringPaint.strokeWidth = 8f
        canvas.save()
        canvas.rotate(angle, cx, cy)
        canvas.drawArc(cx - r * 0.82f, cy - r * 0.82f, cx + r * 0.82f, cy + r * 0.82f, 0f, 80f, false, ringPaint)
        canvas.drawArc(cx - r * 0.82f, cy - r * 0.82f, cx + r * 0.82f, cy + r * 0.82f, 180f, 80f, false, ringPaint)
        canvas.restore()

        ringPaint.strokeWidth = 5f
        canvas.save()
        canvas.rotate(-angle * 1.6f, cx, cy)
        canvas.drawArc(cx - r * 0.62f, cy - r * 0.62f, cx + r * 0.62f, cy + r * 0.62f, 40f, 110f, false, ringPaint)
        canvas.drawArc(cx - r * 0.62f, cy - r * 0.62f, cx + r * 0.62f, cy + r * 0.62f, 220f, 110f, false, ringPaint)
        canvas.restore()

        tickPaint.alpha = alpha
        canvas.save()
        canvas.rotate(angle * 0.5f, cx, cy)
        for (i in 0 until 60) {
            val a = i * 6 * PI / 180
            val len = if (i % 5 == 0) r * 0.07f else r * 0.035f
            canvas.drawLine(
                cx + cos(a).toFloat() * (r * 0.94f - len),
                cy + sin(a).toFloat() * (r * 0.94f - len),
                cx + cos(a).toFloat() * r * 0.94f,
                cy + sin(a).toFloat() * r * 0.94f,
                tickPaint
            )
        }
        canvas.restore()
    }
}
