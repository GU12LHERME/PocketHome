package com.pockethome

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView

/** Usa a posição e escala da imagem já medida, inclusive se há padding de sombra. */
internal class IconHaloView(private val icon: ImageView) : View(icon.context) {
    private val dest = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    var mask: Bitmap? = null
        set(value) {
            if (field !== value) { field = value; invalidate() }
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
        visibility = INVISIBLE
    }

    override fun onDraw(canvas: Canvas) {
        val halo = mask ?: return
        val source = (icon.drawable as? BitmapDrawable)?.bitmap ?: return
        val scale = minOf(icon.width, icon.height).toFloat() / source.width.coerceAtLeast(1)
        if (scale <= 0f) return
        val cx = icon.left - left + icon.width / 2f
        val cy = icon.top - top + icon.height / 2f
        val radius = halo.width * scale / 2f
        dest.set(cx - radius, cy - radius, cx + radius, cy + radius)
        // Acima da sombra: só o lado de fora tem alfa, então não cobre o ícone.
        canvas.drawBitmap(halo, null, dest, paint)
    }
}

internal fun showIconHalo(
    parent: FrameLayout, icon: ImageView, existing: IconHaloView?, mask: Bitmap, visible: Boolean,
): IconHaloView {
    val halo = existing ?: IconHaloView(icon).also {
        parent.addView(it, parent.indexOfChild(icon) + 1,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }
    halo.mask = mask
    halo.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    return halo
}

/** Mantém a máscara só na célula que está focada; ignora entregas de foco antigo. */
internal class FocusHalo(private val parent: FrameLayout, private val icon: ImageView) :
    View.OnAttachStateChangeListener {
    private var overlay: IconHaloView? = null
    private var source: HaloSource? = null
    private var generation = 0
    private var pending: java.util.concurrent.Future<*>? = null

    init { parent.addOnAttachStateChangeListener(this) }

    fun show(next: HaloSource?) {
        if (next?.key == source?.key) return
        cancel()
        source = next
        if (parent.isAttachedToWindow) render()
    }

    private fun render() {
        val request = source ?: return
        val token = ++generation
        pending = AppRepository.requestGlow(icon.context, request) { mask ->
            if (generation == token && parent.isAttachedToWindow && mask != null) {
                overlay = showIconHalo(parent, icon, overlay, mask, visible = true)
            }
        }
    }

    private fun cancel() {
        generation++
        pending?.cancel(false)
        pending = null
        overlay?.apply { visibility = View.INVISIBLE; mask = null }
    }

    override fun onViewAttachedToWindow(v: View) {
        val token = generation
        v.post { if (v.isAttachedToWindow && generation == token) render() }
    }
    override fun onViewDetachedFromWindow(v: View) { cancel() }
}
