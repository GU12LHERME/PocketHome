package com.pockethome

import android.graphics.Bitmap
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
    halo.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    return halo
}
