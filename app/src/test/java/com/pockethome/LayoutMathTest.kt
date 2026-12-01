package com.pockethome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes das contas de layout (grade e barra de abas). Foram as partes que mais deram bug:
 * ícone que não mudava de tamanho deitado, espaço entre linhas encolhendo ícones, aba cortada.
 * Medidas do Retroid Pocket 6: 1080×1920 px, densidade 2,30625.
 */
class LayoutMathTest {
    private val d = 2.30625f
    private fun icon(size: Prefs.IconSize) = (size.dp * d).toInt()
    private val landscapeW = 1920 - 2 * (8 * d).toInt()
    private val landscapeH = 760

    private fun grid(
        portrait: Boolean, size: Prefs.IconSize = Prefs.IconSize.MEDIUM, cols: Int = 0,
        shadow: Boolean = true, labels: Boolean = true,
    ) = LayoutMath.gridSpec(
        width = if (portrait) 1080 else landscapeW, height = if (portrait) 1500 else landscapeH,
        portrait = portrait, chosenCols = cols, iconPx = icon(size), density = d,
        shadow = shadow, labelSp = if (labels) 13f else null,
    )

    @Test fun automaticColumnsFillWidth() {
        val p = grid(portrait = true)
        assertTrue("em pé, Médio: 4 a 6 colunas (veio ${p.cols})", p.cols in 4..6)
        assertTrue("as células dividem a largura toda", 1080 - p.cols * p.cell < p.cols)
    }

    @Test fun chosenColumnsAreRespected() {
        assertEquals(7, grid(portrait = true, cols = 7).cols)
        assertEquals(10, grid(portrait = false, cols = 10).cols)
    }

    @Test fun iconShrinksToFitManyColumns() {
        val g = grid(portrait = true, size = Prefs.IconSize.HUGE, cols = 7)
        assertTrue("o ícone cabe na célula", g.iconPx <= g.cell)
    }

    @Test fun iconSizesStayDifferentInLandscape() {
        // Bug antigo: deitado, todos os tamanhos ficavam iguais.
        val sizes = Prefs.IconSize.entries.map { grid(portrait = false, size = it).iconPx }
        assertEquals("tamanhos crescem", sizes.sorted(), sizes)
        assertEquals("todos diferentes", sizes.size, sizes.toSet().size)
    }

    @Test fun landscapeFitsAboutThreeRows() {
        val g = grid(portrait = false)
        val cellHeight = g.iconPx * 1.32f + 18 * d + (13 * 1.35f + 5) * d
        assertTrue("cabem pelo menos 2,7 fileiras", landscapeH / cellHeight >= 2.7f)
    }

    @Test fun iconNeverTooSmall() {
        val g = grid(portrait = false, size = Prefs.IconSize.SMALL, cols = 12)
        assertTrue(g.iconPx >= (28 * d).toInt())
    }

    @Test fun tabsThatFitKeepFullSize() {
        val f = LayoutMath.tabFit(avail = 1700, textWidth = 900f, count = 6, density = d)
        assertEquals(1f, f.textScale, 0f)
        assertTrue(f.paddingPx <= (14 * d).toInt())
        assertTrue("cabe", 900 + 6 * (2 * f.paddingPx + 4 * d) <= 1700)
    }

    @Test fun manyTabsShrinkPaddingThenText() {
        // 10 abas no RP6 deitado: antes a última ficava cortada.
        val text = 1600f
        val f = LayoutMath.tabFit(avail = 1700, textWidth = text, count = 10, density = d)
        assertEquals((6 * d).toInt(), f.paddingPx)
        assertTrue(f.textScale < 1f && f.textScale >= LayoutMath.MIN_TAB_SCALE)
        assertTrue("cabe", text * f.textScale + 10 * (2 * f.paddingPx + 4 * d) <= 1700 + 1)
    }

    @Test fun textNeverShrinksBelowMinimum() {
        val f = LayoutMath.tabFit(avail = 500, textWidth = 3000f, count = 12, density = d)
        assertEquals(LayoutMath.MIN_TAB_SCALE, f.textScale, 0.0001f)
    }
}
