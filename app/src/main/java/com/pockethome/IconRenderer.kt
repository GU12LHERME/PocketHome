package com.pockethome

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign

/** Desenha ícones no formato escolhido e calcula a cor principal de cada um. */
object IconRenderer {

    fun render(d: Drawable, px: Int, shape: Prefs.IconShape): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (shape == Prefs.IconShape.ORIGINAL) {
            d.setBounds(0, 0, px, px)
            d.draw(canvas)
            return bmp
        }
        val clip = shapePath(shape, px.toFloat())
        canvas.save()
        canvas.clipPath(clip)
        if (d is AdaptiveIconDrawable) {
            // Camadas adaptativas têm 108 unidades, das quais 72 são a área visível:
            // aumenta 25% de cada lado para a parte visível preencher o formato.
            val extra = (px * 0.25f).toInt()
            d.background?.apply { setBounds(-extra, -extra, px + extra, px + extra); draw(canvas) }
            d.foreground?.apply { setBounds(-extra, -extra, px + extra, px + extra); draw(canvas) }
        } else {
            // Ícone comum: fundo claro no formato e o ícone um pouco menor no centro.
            canvas.drawColor(0xFFF2F2F2.toInt())
            val inset = (px * 0.12f).toInt()
            d.setBounds(inset, inset, px - inset, px - inset)
            d.draw(canvas)
        }
        canvas.restore()
        return bmp
    }

    private fun shapePath(shape: Prefs.IconShape, s: Float): Path = Path().apply {
        when (shape) {
            Prefs.IconShape.CIRCLE -> addCircle(s / 2, s / 2, s / 2, Path.Direction.CW)
            Prefs.IconShape.ROUNDED -> addRoundRect(RectF(0f, 0f, s, s), s * 0.22f, s * 0.22f, Path.Direction.CW)
            Prefs.IconShape.SQUIRCLE -> {
                // Superelipse (n = 4): cantos bem suaves, como os ícones de alguns sistemas.
                val r = s / 2
                val steps = 72
                for (i in 0..steps) {
                    val t = 2 * Math.PI * i / steps
                    val c = kotlin.math.cos(t); val sn = kotlin.math.sin(t)
                    val x = r + r * sign(c) * abs(c).pow(0.5)
                    val y = r + r * sign(sn) * abs(sn).pow(0.5)
                    if (i == 0) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
                }
                close()
            }
            Prefs.IconShape.ORIGINAL -> addRect(0f, 0f, s, s, Path.Direction.CW)
        }
    }

    /**
     * Deriva um halo externo do canal alfa do ícone, antes da sombra comum.
     * Assim círculos, ícones adaptativos e recortes irregulares seguem o desenho real.
     * Roda no worker de ícones; o foco só mostra/esconde o bitmap resultante.
     */
    fun selectionGlow(icon: Bitmap): Bitmap {
        val px = icon.width
        val margin = (px * 0.15f).toInt().coerceAtLeast(6)
        val out = Bitmap.createBitmap(px + margin * 2, px + margin * 2, Bitmap.Config.ARGB_8888)
        val alpha = icon.extractAlpha()
        try {
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            fun bloom(color: Int, radius: Float, opacity: Int) {
                paint.color = color
                paint.alpha = opacity
                paint.maskFilter = BlurMaskFilter(radius.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                canvas.drawBitmap(alpha, margin.toFloat(), margin.toFloat(), paint)
            }
            fun rim(color: Int, radius: Float, opacity: Int) {
                paint.color = color
                paint.alpha = opacity
                paint.maskFilter = null
                val diagonal = radius * 0.707f
                for (x in -1..1) for (y in -1..1) {
                    if (x == 0 && y == 0) continue
                    val step = if (x != 0 && y != 0) diagonal else radius
                    canvas.drawBitmap(alpha, margin + x * step, margin + y * step, paint)
                }
            }
            // Tubo de neon branco: núcleo nítido e duas camadas de halo, sem cor do tema.
            bloom(Color.WHITE, px * 0.080f, 108)
            bloom(Color.WHITE, px * 0.039f, 174)
            rim(Color.WHITE, (px * 0.028f).coerceAtLeast(2f), 112)
            rim(Color.WHITE, (px * 0.016f).coerceAtLeast(1.2f), 255)
            paint.maskFilter = null
            paint.alpha = 255
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
            canvas.drawBitmap(alpha, margin.toFloat(), margin.toFloat(), paint)
        } finally {
            alpha.recycle()
        }
        return out
    }

    /** Quanto a imagem cresce para caber a sombra (10% de cada lado). */
    const val SHADOW_RATIO = 1.2f

    /**
     * Devolve o ícone com uma sombra suave embaixo, já desenhada na imagem
     * (custo zero na hora de desenhar a grade). A imagem fica [SHADOW_RATIO] vezes maior.
     */
    fun addShadow(icon: Bitmap): Bitmap {
        val px = icon.width
        val margin = ((px * SHADOW_RATIO - px) / 2f).toInt()
        val out = Bitmap.createBitmap(px + 2 * margin, px + 2 * margin, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val alpha = icon.extractAlpha()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x70000000
            maskFilter = BlurMaskFilter(px * 0.05f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawBitmap(alpha, margin.toFloat(), margin + px * 0.035f, paint)
        canvas.drawBitmap(icon, margin.toFloat(), margin.toFloat(), null)
        alpha.recycle()
        return out
    }

    /** Cor principal "viva" do ícone (ignora transparente, branco, preto e cinza). */
    fun dominantColor(bmp: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(bmp, 16, 16, true)
        val hsv = FloatArray(3)
        var r = 0.0; var g = 0.0; var b = 0.0; var weight = 0.0
        var ar = 0.0; var ag = 0.0; var ab = 0.0; var n = 0
        for (y in 0 until 16) for (x in 0 until 16) {
            val c = small.getPixel(x, y)
            if (Color.alpha(c) < 128) continue
            ar += Color.red(c); ag += Color.green(c); ab += Color.blue(c); n++
            Color.colorToHSV(c, hsv)
            if (hsv[1] < 0.25f || hsv[2] < 0.2f) continue
            val w = (hsv[1] * hsv[2]).toDouble()
            r += Color.red(c) * w; g += Color.green(c) * w; b += Color.blue(c) * w; weight += w
        }
        if (small !== bmp) small.recycle()
        val base = when {
            weight > 0 -> Color.rgb((r / weight).toInt(), (g / weight).toInt(), (b / weight).toInt())
            n > 0 -> Color.rgb((ar / n).toInt(), (ag / n).toInt(), (ab / n).toInt())
            else -> Color.GRAY
        }
        // Deixa a cor viva mas não estourada, boa para um brilho de fundo.
        Color.colorToHSV(base, hsv)
        hsv[1] = hsv[1].coerceIn(0.45f, 0.9f)
        hsv[2] = 0.75f
        return Color.HSVToColor(hsv)
    }
}
