package com.pockethome

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Testes da detecção de categorias (rodam no GitHub a cada build).
 * Se alguém mudar as regras e um app conhecido mudar de aba sem querer, o build acusa.
 */
class CategorizerTest {

    private fun app(pkg: String, category: Int = ApplicationInfo.CATEGORY_UNDEFINED, system: Boolean = false) =
        ApplicationInfo().apply {
            packageName = pkg
            this.category = category
            flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
        }

    private fun cat(pkg: String, label: String = "", category: Int = ApplicationInfo.CATEGORY_UNDEFINED, system: Boolean = false) =
        Categorizer.categorize(app(pkg, category, system), label)

    @Test fun emuladores() {
        assertEquals(Category.EMULATORS, cat("com.retroarch.aarch64"))
        assertEquals(Category.EMULATORS, cat("org.dolphinemu.dolphinemu"))
        assertEquals(Category.EMULATORS, cat("org.ppsspp.ppssppgold"))
        assertEquals(Category.EMULATORS, cat("com.armsx2"))
        assertEquals(Category.EMULATORS, cat("xyz.nethersx2"))
        // Emulador que se declara jogo continua em Emuladores
        assertEquals(Category.EMULATORS, cat("org.vita3k.emulator", category = ApplicationInfo.CATEGORY_GAME))
    }

    @Test fun jogosPelaCategoriaDoAndroid() {
        assertEquals(Category.GAMES, cat("com.mojang.minecraftpe", category = ApplicationInfo.CATEGORY_GAME))
        assertEquals(Category.GAMES, cat("com.valvesoftware.steamlink"))
    }

    @Test fun categoriasDeclaradas() {
        assertEquals(Category.MUSIC, cat("com.example.player", category = ApplicationInfo.CATEGORY_AUDIO))
        assertEquals(Category.VIDEO, cat("com.example.tv", category = ApplicationInfo.CATEGORY_VIDEO))
        assertEquals(Category.SOCIAL, cat("com.example.chat", category = ApplicationInfo.CATEGORY_SOCIAL))
    }

    @Test fun palavrasNoPacote() {
        assertEquals(Category.SOCIAL, cat("com.whatsapp"))
        assertEquals(Category.SOCIAL, cat("com.discord"))
        assertEquals(Category.VIDEO, cat("com.google.android.youtube"))
        assertEquals(Category.MUSIC, cat("com.spotify.music"))
        assertEquals(Category.FINANCE, cat("com.nu.production"))
        assertEquals(Category.SHOPPING, cat("com.alibaba.aliexpresshd"))
        assertEquals(Category.GOV, cat("br.gov.meugovbr"))
        assertEquals(Category.PRODUCTIVITY, cat("com.anthropic.claude"))
        assertEquals(Category.TOOLS, cat("com.brave.browser"))
    }

    @Test fun sistemaEOutros() {
        assertEquals(Category.TOOLS, cat("com.vendor.something", system = true))
        assertEquals(Category.OTHER, cat("com.desconhecido.app"))
    }

    @Test fun motivoExplicado() {
        val (c, motivo) = Categorizer.explain(app("com.retroarch"), "RetroArch")
        assertEquals(Category.EMULATORS, c)
        assertTrue(motivo, motivo.contains("retroarch"))
    }
}
