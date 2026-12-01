package com.pockethome

/**
 * Contas de layout sem nada do Android, para poderem ser testadas (app/src/test).
 * Tudo em pixels; [density] converte dp em px (px = dp × density).
 */
object LayoutMath {

    // ---------------------------------------------------------------- Célula da grade
    //
    // A célula tem tamanho FIXO, que só depende do tamanho do ícone: nomes, sombra, tamanho
    // dos nomes, formato e papel de parede não mudam o tamanho nem a posição de nada.
    //
    //   recuo de cima (6 dp)
    //   espaço do ícone = ícone × 1,2   (cabe a sombra e o aumento na seleção)
    //   intervalo (2 dp)
    //   espaço do nome = linha de 15 sp (o maior tamanho de nome)
    //   recuo de baixo (8 dp)
    //
    // Sem nomes, o ícone fica centralizado na mesma célula.

    /** Espaço do ícone em relação ao ícone (igual à imagem com sombra). */
    const val SLOT_RATIO = IconRenderer.SHADOW_RATIO
    const val PAD_TOP_DP = 6f
    const val GAP_DP = 2f
    const val PAD_BOTTOM_DP = 8f
    const val PAD_SIDE_DP = 4f
    /** Altura reservada ao nome: uma linha do maior tamanho (15 sp) com folga. */
    const val LABEL_LINE_SP = 15f * 1.32f

    fun slotPx(iconPx: Int) = Math.round(iconPx * SLOT_RATIO)
    /** @param textDensity densidade do texto (densidade × escala da fonte do sistema) */
    fun labelPx(textDensity: Float) = Math.round(LABEL_LINE_SP * textDensity)
    fun cellHeight(iconPx: Int, density: Float, textDensity: Float) =
        Math.round((PAD_TOP_DP + GAP_DP + PAD_BOTTOM_DP) * density) + slotPx(iconPx) + labelPx(textDensity)

    /** Colunas, largura de cada célula e tamanho final do ícone na grade. */
    data class GridSpec(val cols: Int, val cell: Int, val iconPx: Int)

    /** Altura reservada a barra de abas, fileira de dicas e margens ao calcular a grade deitada. */
    const val LANDSCAPE_CHROME_DP = 130f

    /**
     * @param chosenCols colunas escolhidas pelo usuário (0 = automático)
     * @param iconPx tamanho do ícone escolhido (Pequeno/Médio/Grande/Enorme), em px
     * @param screenHeight altura da tela disponível (deitado), em px. Usa a tela e não a grade:
     *   mostrar/esconder dicas, a fileira Continuar ou a tela cheia não mudam os ícones.
     *
     * Só Tamanho dos ícones e Colunas mudam o tamanho do ícone. Espaço entre linhas só afasta
     * as fileiras.
     */
    fun gridSpec(
        width: Int, screenHeight: Int, portrait: Boolean, chosenCols: Int, iconPx: Int,
        density: Float, textDensity: Float = density,
    ): GridSpec {
        fun dp(v: Float) = v * density
        val minCell = slotPx(iconPx) + dp(PAD_SIDE_DP * 2).toInt()
        val cols = if (chosenCols > 0) chosenCols else (width / minCell).coerceIn(3, 12)
        val cell = width / cols
        // Muitas colunas: o ícone encolhe para o espaço do ícone caber na célula.
        var px = minOf(iconPx, ((cell - dp(PAD_SIDE_DP * 2)) / SLOT_RATIO).toInt())
        // Deitado (pouca altura): reduz os ícones na mesma proporção para caber ~2,75 fileiras
        // no tamanho Médio. É uma escala, não um teto: Pequeno/Grande/Enorme continuam diferentes.
        if (!portrait && screenHeight > 0) {
            val gridHeight = screenHeight - dp(LANDSCAPE_CHROME_DP)
            val fixed = cellHeight(0, density, textDensity)
            val fit = ((gridHeight / 2.75f - fixed) / SLOT_RATIO).toInt()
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
