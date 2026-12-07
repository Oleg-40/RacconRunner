package com.raccoon.run

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

class WheelView(context: Context) : View(context) {

    var prizes: Array<String> = emptyArray()
    var colors: IntArray = intArrayOf()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var angle = 0f
    private var spinning = false
    private var onDone: (() -> Unit)? = null
    private val startAngle = -90f

    fun spinTo(index: Int, done: () -> Unit) {
        if (spinning) return
        spinning = true
        onDone = done
        val count = prizes.size.coerceAtLeast(1)
        val sector = 360f / count
        val targetCenter = startAngle + sector * index + sector / 2f
        val turns = 6
        val target = 360f * turns + (270f - targetCenter)
        angle = 0f
        spinStart = System.currentTimeMillis()
        targetAngle = target
        invalidate()
        postDelayed({ loop() }, 16L)
    }

    private var spinStart = 0L
    private var targetAngle = 0f
    private val spinDuration = 3200f

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.50f

        val now = System.currentTimeMillis()
        if (spinning) {
            val t = ((now - spinStart) / spinDuration).coerceIn(0f, 1f)
            val ease = 1f - (1f - t) * (1f - t) * (1f - t)
            angle = targetAngle * ease
            if (t >= 1f) {
                spinning = false
                val cb = onDone
                onDone = null
                cb?.invoke()
            }
        }

        val count = prizes.size.coerceAtLeast(1)
        val sector = 360f / count

        paint.style = Paint.Style.FILL
        for (i in 0 until count) {
            val from = startAngle + sector * i + angle
            paint.color = if (colors.isNotEmpty() && i < colors.size) colors[i] else 0xFF555555.toInt()
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), from, sector, true, paint)
        }

        // тонкие ленты между секторами
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.012f
        paint.color = 0x55FFFFFF
        for (i in 0 until count) {
            val ang = Math.toRadians((startAngle + sector * i + angle).toDouble())
            c.drawLine(cx, cy, cx + (cos(ang) * r).toFloat(), cy + (sin(ang) * r).toFloat(), paint)
        }

        // обод
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.06f
        paint.color = 0xFFFFD54F.toInt()
        c.drawCircle(cx, cy, r, paint)

        // центр
        paint.style = Paint.Style.FILL
        paint.color = 0xFF2B1B3A.toInt()
        c.drawCircle(cx, cy, r * 0.13f, paint)

        // указатель сверху — крупный, с белой обводкой
        val ptr = android.graphics.Path()
        ptr.moveTo(cx, cy - r + r * 0.10f)
        ptr.lineTo(cx - r * 0.13f, cy - r - r * 0.20f)
        ptr.lineTo(cx + r * 0.13f, cy - r - r * 0.20f)
        ptr.close()
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFEB3B.toInt()
        c.drawPath(ptr, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.028f
        paint.color = 0xFF212121.toInt()
        c.drawPath(ptr, paint)
        paint.style = Paint.Style.FILL
    }

    private fun loop() {
        if (spinning) {
            invalidate()
            postDelayed({ loop() }, 16L)
        }
    }
}

// Маленькая иконка колеса для главного меню
class WheelIconView(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val palette = intArrayOf(
        0xFFF9A825.toInt(), 0xFF43A047.toInt(), 0xFFE53935.toInt(), 0xFFE8A33D.toInt(),
        0xFF42A5F5.toInt(), 0xFFFF7043.toInt(), 0xFFAB47BC.toInt(), 0xFFD81B60.toInt()
    )

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.44f
        val count = palette.size
        val sector = 360f / count

        paint.style = Paint.Style.FILL
        for (i in 0 until count) {
            paint.color = palette[i]
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f + sector * i, sector, true, paint)
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.09f
        paint.color = 0xFFFFD54F.toInt()
        c.drawCircle(cx, cy, r, paint)

        paint.style = Paint.Style.FILL
        paint.color = 0xFF2B1B3A.toInt()
        c.drawCircle(cx, cy, r * 0.22f, paint)

        // указатель
        val ptr = android.graphics.Path()
        ptr.moveTo(cx, cy - r - r * 0.02f)
        ptr.lineTo(cx - r * 0.14f, cy - r - r * 0.30f)
        ptr.lineTo(cx + r * 0.14f, cy - r - r * 0.30f)
        ptr.close()
        paint.color = 0xFFE53935.toInt()
        c.drawPath(ptr, paint)
    }
}
