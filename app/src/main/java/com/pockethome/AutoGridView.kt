package com.pockethome

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.GridView

/**
 * GridView que decide colunas e tamanho dos ícones DENTRO da medição, já com a largura nova.
 *
 * Correção do bug de ícones cortados ao girar a tela: antes o cálculo rodava depois do layout
 * (com a largura antiga ou num segundo layout que às vezes não acontecia), e a grade ficava
 * com colunas do modo deitado e ícones grandes demais para a tela em pé.
 */
class AutoGridView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = android.R.attr.gridViewStyle,
) : GridView(context, attrs, defStyle) {

    /** Recebe (largura útil, é retrato?) e aplica colunas/ícones antes de a grade se medir. */
    var onSpec: ((width: Int, portrait: Boolean) -> Unit)? = null

    private var lastWidth = -1
    private var lastPortrait: Boolean? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = View.MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val height = View.MeasureSpec.getSize(heightMeasureSpec)
        val portrait = height > View.MeasureSpec.getSize(widthMeasureSpec)
        if (width > 0 && (width != lastWidth || portrait != lastPortrait)) {
            lastWidth = width
            lastPortrait = portrait
            onSpec?.invoke(width, portrait)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Força recalcular (mudou tamanho do ícone, colunas escolhidas...). */
    fun recomputeSpec() {
        lastWidth = -1
        requestLayout()
    }
}
