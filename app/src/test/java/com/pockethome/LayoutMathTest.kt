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
    /** Altura da tela deitada no RP6 (1080 px menos a barra de status). */
    private val landscapeScreenH = 1024

    private fun grid(portrait: Boolean, size: Prefs.IconSize = Prefs.IconSize.MEDIUM, cols: Int = 0) =
        LayoutMath.gridSpec(
            width = if (portrait) 1080 else landscapeW, screenHeight = if (portrait) 1920 else landscapeScreenH,
            portrait = portrait, chosenCols = cols, iconPx = icon(size), density = d,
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
        val gridH = landscapeScreenH - LayoutMath.LANDSCAPE_CHROME_DP * d
        val rows = gridH / LayoutMath.cellHeight(g.iconPx, d, d)
        assertTrue("cabem cerca de 2,75 fileiras (veio $rows)", rows >= 2.7f)
    }

    @Test fun cellFitsIconShadowSelectionAndLargestLabel() {
        val icon = icon(Prefs.IconSize.MEDIUM)
        val slot = LayoutMath.slotPx(icon)
        assertTrue("sombra cabe", slot >= (icon * IconRenderer.SHADOW_RATIO).toInt())
        assertTrue("ícone aumentado na seleção cabe", slot >= (icon * AppAdapter.SELECTED_SCALE).toInt())
        assertTrue("nome de 15 sp cabe", LayoutMath.labelPx(d) >= (15 * 1.17f * d).toInt())
        assertTrue("fonte do sistema maior: espaço do nome cresce", LayoutMath.labelPx(d * 1.3f) > LayoutMath.labelPx(d))
    }

    @Test fun iconFitsColumnWidth() {
        for (cols in 3..12) {
            val g = grid(portrait = false, size = Prefs.IconSize.HUGE, cols = cols)
            assertTrue("$cols colunas: espaço do ícone cabe na célula", LayoutMath.slotPx(g.iconPx) <= g.cell || g.iconPx == (28 * d).toInt())
        }
    }

    @Test fun allNineSizesFitAndGrow() {
        assertEquals(9, Prefs.IconSize.entries.size)
        for (portrait in listOf(true, false)) {
            val px = Prefs.IconSize.entries.map { grid(portrait = portrait, size = it).iconPx }
            assertEquals("em pé=$portrait: tamanhos crescem", px.sorted(), px)
            assertEquals("em pé=$portrait: todos diferentes", px.size, px.toSet().size)
        }
        // 14 colunas deitado com o menor ícone ainda cabe.
        val g = grid(portrait = false, size = Prefs.IconSize.TINY, cols = 14)
        assertTrue(LayoutMath.slotPx(g.iconPx) <= g.cell)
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
