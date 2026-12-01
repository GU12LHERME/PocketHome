package com.pockethome

/**
 * Contas de layout sem nada do Android, para poderem ser testadas (app/src/test).
 * Tudo em pixels; [density] converte dp em px (px = dp × density).
 */
object LayoutMath {

    /** Colunas, largura de cada célula e tamanho final do ícone na grade. */
    data class GridSpec(val cols: Int, val cell: Int, val iconPx: Int)

    /**
     * @param chosenCols colunas escolhidas pelo usuário (0 = automático)
     * @param iconPx tamanho do ícone escolhido (Pequeno/Médio/Grande/Enorme), em px
     * @param height altura útil da grade (deitado), como se a fileira Continuar não existisse
     *
     * Sombra, nomes e tamanho dos nomes NÃO entram na conta: ligar/desligar essas opções não
     * muda o tamanho dos ícones (a conta supõe sempre o caso mais alto: com sombra e nomes médios).
     */
    fun gridSpec(
        width: Int, height: Int, portrait: Boolean, chosenCols: Int, iconPx: Int, density: Float,
    ): GridSpec {
        fun dp(v: Float) = v * density
        val minCell = iconPx + dp(20f).toInt()
        val cols = if (chosenCols > 0) chosenCols else (width / minCell).coerceIn(3, 12)
        val cell = width / cols
        // Muitas colunas: o ícone encolhe para caber na célula.
        var px = minOf(iconPx, cell - dp(12f).toInt())
        // Deitado (pouca altura): reduz os ícones na mesma proporção para caber ~2,75 fileiras
        // no tamanho Médio. É uma escala, não um teto: Pequeno/Grande/Enorme continuam diferentes.
        if (!portrait && height > 0) {
            // Altura de uma célula ≈ ícone × k (sombra + aumento na seleção) + recuos + nome.
            val k = 1.32f
            val textPx = dp(Prefs.TextSize.MEDIUM.sp * 1.35f + 5f).toInt()
            // O espaço entre linhas NÃO entra aqui: ele afasta as fileiras, não encolhe os ícones.
            val fit = (((height / 2.75f).toInt() - dp(18f).toInt() - textPx) / k).toInt()
            val mediumPx = dp(Prefs.IconSize.MEDIUM.dp.toFloat())
            if (fit > 0 && fit < mediumPx) px = minOf(px, (iconPx * fit / mediumPx).toInt())
        }
        px = px.coerceAtLeast(dp(28f).toInt())
        return GridSpec(cols, cell, px)
    }

    /** Espaço em volta do texto de cada aba e escala da letra (1 = 15 sp). */
    data class TabFit(val paddingPx: Int, val textScale: Float)

    /**
     * Faz as abas caberem em [avail] px: primeiro diminui o espaço em volta do texto
     * (de 14 até 6 dp); se ainda faltar, reduz a letra até 12,5/15. Se nem assim couber,
     * a barra rola (com a borda esmaecida).
     * @param textWidth soma da largura dos textos de todas as abas, em 15 sp
     */
    fun tabFit(avail: Int, textWidth: Float, count: Int, density: Float): TabFit {
        if (avail <= 0 || count <= 0 || textWidth <= 0f) return TabFit((14 * density).toInt(), 1f)
        val margins = count * 4 * density
        val minPad = 6 * density
        val maxPad = 14 * density
        val pad = (avail - textWidth - margins) / (2 * count)
        if (pad >= minPad) return TabFit(pad.coerceAtMost(maxPad).toInt(), 1f)
        val scale = ((avail - margins - 2 * count * minPad) / textWidth).coerceIn(MIN_TAB_SCALE, 1f)
        return TabFit(minPad.toInt(), scale)
    }

    const val MIN_TAB_SCALE = 12.5f / 15f
}
