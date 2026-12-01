package com.pockethome

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

/*
 * Fundos sem "faixas": telas de 8 bits mostram degraus visíveis em degradês escuros.
 * Estes drawables usam várias paradas de cor com curva suave e pontilhamento (dither),
 * que espalha os degraus e deixa a transição lisa.
 */

/** Degradê vertical do fundo, com o meio levemente puxado para a cor de cima (transição mais longa). */
class SmoothBackgroundDrawable(private var top: Int, private var bottom: Int) : Drawable() {
    private val paint = Paint(Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun setColors(top: Int, bottom: Int) {
        if (this.top == top && this.bottom == bottom) return
        this.top = top; this.bottom = bottom
        rebuild(bounds); invalidateSelf()
    }

    override fun onBoundsChange(b: Rect) = rebuild(b)

    private fun rebuild(b: Rect) {
        if (b.isEmpty) return
        val stops = floatArrayOf(0f, 0.35f, 0.7f, 1f)
        val colors = stops.map { blend(top, bottom, ease(it)) }.toIntArray()
        paint.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), colors, stops, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) = canvas.drawRect(bounds, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/**
 * Brilho do fundo dinâmico: luz suave vinda do topo, sumindo aos poucos (sem borda visível).
 */
class GlowDrawable : Drawable() {
    private val paint = Paint(Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)
    var color: Int = Color.TRANSPARENT
        set(v) { if (field != v) { field = v; rebuild(bounds); invalidateSelf() } }

    override fun onBoundsChange(b: Rect) = rebuild(b)

    private fun rebuild(b: Rect) {
        if (b.isEmpty || Color.alpha(color) == 0) { paint.shader = null; return }
        val w = b.width().toFloat(); val h = b.height().toFloat()
        val radius = maxOf(w, h) * 1.05f
        // Queda em curva (não linear): forte perto do topo e some bem devagar.
        val stops = floatArrayOf(0f, 0.15f, 0.3f, 0.45f, 0.6f, 0.75f, 0.9f, 1f)
        val maxA = 0x40
        val colors = stops.map { s ->
            val a = (maxA * (1 - s).let { it * it * (3 - 2 * it) }).toInt() // suavização (smoothstep)
            Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }.toIntArray()
        paint.shader = RadialGradient(w / 2f, -h * 0.12f, radius, colors, stops, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) { if (paint.shader != null) canvas.drawRect(bounds, paint) }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

private fun ease(t: Float) = t * t * (3 - 2 * t)

private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
    (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
    (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
    (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
)
