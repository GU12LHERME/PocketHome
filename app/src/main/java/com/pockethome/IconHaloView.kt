package com.pockethome

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.roundToInt

/** Monta a camada atrás do ícone sem alterar o tamanho da célula nem capturar toque/foco. */
internal fun showIconHalo(
    parent: FrameLayout,
    existing: ImageView?,
    mask: Bitmap,
    displayPx: Int,
    renderPx: Int,
    accent: Int,
    visible: Boolean,
): ImageView {
    val size = (mask.width * displayPx.toFloat() / renderPx.coerceAtLeast(1)).roundToInt()
        .coerceIn(displayPx, displayPx * 2)
    val halo = existing ?: ImageView(parent.context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
        visibility = View.INVISIBLE
        parent.addView(this, 0, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
    }
    val lp = halo.layoutParams as FrameLayout.LayoutParams
    if (lp.width != size) {
        lp.width = size
        lp.height = size
        halo.layoutParams = lp
    }
    if (halo.tag !== mask) {
        halo.setImageBitmap(mask)
        halo.tag = mask
    }
    // Uma ponta de branco melhora a visibilidade com temas de cor de destaque escura.
    fun soften(channel: Int) = (channel * 0.78f + 255f * 0.22f).roundToInt()
    val tint = Color.rgb(soften(Color.red(accent)), soften(Color.green(accent)), soften(Color.blue(accent)))
    if (halo.imageTintList?.defaultColor != tint) halo.imageTintList = ColorStateList.valueOf(tint)
    halo.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    return halo
}
