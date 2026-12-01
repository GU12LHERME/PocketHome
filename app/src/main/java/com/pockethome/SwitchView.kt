package com.pockethome

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Interruptor visual (liga/desliga) desenhado à mão, com o deslizar da bolinha animado. */
@android.annotation.SuppressLint("ViewConstructor") // criado só por código (precisa da cor de destaque)
class SwitchView(context: Context, private val accent: Int) : View(context) {
    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val rect = RectF()
    private var pos = 0f // 0 = desligado, 1 = ligado
    private var anim: ValueAnimator? = null

    var checked = false
        private set

    fun setChecked(on: Boolean, animate: Boolean) {
        checked = on
        anim?.cancel()
        val target = if (on) 1f else 0f
        if (!animate) { pos = target; invalidate(); return }
        anim = ValueAnimator.ofFloat(pos, target).apply {
            duration = 150
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension((40 * d).toInt(), (24 * d).toInt())

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        rect.set(0f, h * 0.18f, w, h * 0.82f)
        // trilho: cinza → cor de destaque
        val off = 0x40FFFFFF
        track.color = blend(off, Color.argb(0xCC, Color.red(accent), Color.green(accent), Color.blue(accent)), pos)
        canvas.drawRoundRect(rect, rect.height() / 2, rect.height() / 2, track)
        val r = h * 0.42f
        val cx = r + (w - 2 * r) * pos
        canvas.drawCircle(cx, h / 2, r, thumb)
    }

    private fun blend(a: Int, b: Int, t: Float) = Color.argb(
        (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t).toInt(),
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )
}
