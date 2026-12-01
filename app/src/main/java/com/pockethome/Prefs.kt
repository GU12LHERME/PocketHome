package com.pockethome

import android.content.ComponentName
import android.content.Context
import android.graphics.Color

/** Todas as configurações do launcher, guardadas em SharedPreferences. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("pockethome", Context.MODE_PRIVATE)

    // ------------------------------------------------------------ Opções fixas

    enum class IconSize(val label: String, val dp: Int) {
        TINY("Mínimo", 40), SMALL("Pequeno", 48), SMALL_PLUS("Pequeno +", 56), MEDIUM("Médio", 64),
        MEDIUM_PLUS("Médio +", 72), LARGE("Grande", 80), LARGE_PLUS("Grande +", 88), HUGE("Enorme", 96),
        GIANT("Gigante", 112),
    }

    /** Quando mostrar o nome do app embaixo do ícone. */
    enum class LabelMode(val label: String) {
        ALWAYS("Sempre"), SELECTED("Só no selecionado"), NEVER("Nunca")
    }

    /** Como o app selecionado é destacado na grade. */
    enum class SelectStyle(val label: String) {
        CARD("Cartão"), OUTLINE("Contorno"), ZOOM("Só aumentar o ícone")
    }

    enum class WaveSpeed(val label: String, val factor: Float) {
        SLOW("Lenta", 0.55f), NORMAL("Normal", 1f), FAST("Rápida", 1.7f)
    }

    enum class WaveStrength(val label: String, val factor: Float) {
        SOFT("Suave", 0.55f), NORMAL("Normal", 1f), STRONG("Forte", 1.6f)
    }

    enum class Accent(val label: String, val color: Int) {
        BLUE("Azul", 0xFF4FC3F7.toInt()),
        GREEN("Verde", 0xFF66BB6A.toInt()),
        PURPLE("Roxo", 0xFFB388FF.toInt()),
        PINK("Rosa", 0xFFFF6E9C.toInt()),
        ORANGE("Laranja", 0xFFFFA726.toInt()),
        RED("Vermelho", 0xFFEF5350.toInt()),
        CYAN("Ciano", 0xFF26C6DA.toInt()),
        TEAL("Turquesa", 0xFF1DE9B6.toInt()),
        LIME("Lima", 0xFFC6FF00.toInt()),
        YELLOW("Amarelo", 0xFFFFD54F.toInt()),
        GOLD("Dourado", 0xFFFFB300.toInt()),
        WHITE("Branco", Color.WHITE),
    }

    enum class Background(val label: String, val top: Int, val bottom: Int) {
        GRAPHITE("Grafite", 0xFF15191F.toInt(), 0xFF0C0E12.toInt()),
        BLACK("Preto (AMOLED)", Color.BLACK, Color.BLACK),
        NIGHT("Azul-noite", 0xFF13233A.toInt(), 0xFF070D16.toInt()),
        PURPLE("Roxo escuro", 0xFF2A1740.toInt(), 0xFF0D0716.toInt()),
        GREEN("Verde escuro", 0xFF0F2A22.toInt(), 0xFF06120E.toInt()),
        OCEAN("Oceano", 0xFF0B2E3A.toInt(), 0xFF041218.toInt()),
        WINE("Vinho", 0xFF35111E.toInt(), 0xFF12060A.toInt()),
        SUNSET("Pôr do sol", 0xFF3A1D2E.toInt(), 0xFF140A10.toInt()),
        COFFEE("Café", 0xFF2B1F17.toInt(), 0xFF0F0B08.toInt()),
        SLATE("Ardósia", 0xFF232A35.toInt(), 0xFF0E1116.toInt()),
        RETRO("Retrô", 0xFF241A45.toInt(), 0xFF0C0818.toInt()),
    }

    /** Temas prontos: combinação de fundo, cor de destaque e fundo dinâmico. */
    enum class Theme(val label: String, val background: Background, val accent: Accent, val ambient: Ambient) {
        DEFAULT("Padrão", Background.GRAPHITE, Accent.BLUE, Ambient.APP),
        AMOLED("AMOLED", Background.BLACK, Accent.WHITE, Ambient.OFF),
        MIDNIGHT("Meia-noite", Background.NIGHT, Accent.CYAN, Ambient.APP),
        OCEAN("Oceano", Background.OCEAN, Accent.TEAL, Ambient.APP),
        FOREST("Floresta", Background.GREEN, Accent.LIME, Ambient.APP),
        WINE("Vinho", Background.WINE, Accent.PINK, Ambient.APP),
        SUNSET("Pôr do sol", Background.SUNSET, Accent.ORANGE, Ambient.APP),
        COFFEE("Café", Background.COFFEE, Accent.GOLD, Ambient.OFF),
        RETRO("Retrô", Background.RETRO, Accent.YELLOW, Ambient.APP),
        NEON("Neon", Background.BLACK, Accent.PURPLE, Ambient.APP),
        SLATE("Ardósia", Background.SLATE, Accent.WHITE, Ambient.OFF),
        CRIMSON("Carmim", Background.GRAPHITE, Accent.RED, Ambient.APP),
    }

    /** Tema atual, se a combinação bater com um tema pronto. */
    fun currentTheme(): Theme? = Theme.entries.firstOrNull { it.background == background && it.accent == accent && it.ambient == ambient }

    fun applyTheme(t: Theme) {
        background = t.background
        accent = t.accent
        ambient = t.ambient
    }

    enum class Sort(val label: String) {
        ALPHA("Ordem alfabética"), MOST_USED("Mais usados"), RECENT("Usados recentemente")
    }

    enum class Spacing(val label: String, val dp: Int) {
        COMPACT("Compacto", 0), NORMAL("Normal", 8), WIDE("Amplo", 24)
    }

    enum class TextSize(val label: String, val sp: Float) {
        SMALL("Pequeno", 11f), MEDIUM("Médio", 13f), LARGE("Grande", 15f)
    }

    enum class IconShape(val label: String) {
        ORIGINAL("Original"), ROUNDED("Quadrado arredondado"), SQUIRCLE("Squircle"), CIRCLE("Círculo")
    }

    enum class Ambient(val label: String) {
        OFF("Desligado"), APP("Cor do app selecionado"), WALLPAPER("Cor do papel de parede")
    }

    enum class Dim(val label: String, val alpha: Int) {
        NONE("Nenhum", 0), LOW("Leve", 64), MEDIUM("Médio", 120), HIGH("Forte", 180)
    }

    // ------------------------------------------------------------ Aparência

    var iconSize: IconSize
        get() = enumOr(KEY_ICON_SIZE, IconSize.MEDIUM)
        set(v) = putEnum(KEY_ICON_SIZE, v)

    var accent: Accent
        get() = enumOr(KEY_ACCENT, Accent.BLUE)
        set(v) = putEnum(KEY_ACCENT, v)

    var background: Background
        get() = enumOr(KEY_BACKGROUND, Background.GRAPHITE)
        set(v) = putEnum(KEY_BACKGROUND, v)

    var dim: Dim
        get() = enumOr(KEY_DIM, Dim.LOW)
        set(v) = putEnum(KEY_DIM, v)

    var sort: Sort
        get() = enumOr(KEY_SORT, Sort.ALPHA)
        set(v) = putEnum(KEY_SORT, v)

    /** Nomes: Sempre / Só no selecionado / Nunca (antes era só liga/desliga, que vira Sempre/Nunca). */
    var labelMode: LabelMode
        get() = enumOr(KEY_LABEL_MODE, if (sp.getBoolean(KEY_LABELS, true)) LabelMode.ALWAYS else LabelMode.NEVER)
        set(v) = putEnum(KEY_LABEL_MODE, v)

    /** Algum nome aparece (sempre ou no selecionado)? */
    val showLabels: Boolean get() = labelMode != LabelMode.NEVER

    var selectStyle: SelectStyle
        get() = enumOr(KEY_SELECT_STYLE, SelectStyle.CARD)
        set(v) = putEnum(KEY_SELECT_STYLE, v)

    /** O ícone selecionado fica um pouco maior (com "Só aumentar o ícone", sempre fica). */
    var selectZoom: Boolean
        get() = selectStyle == SelectStyle.ZOOM || sp.getBoolean(KEY_SELECT_ZOOM, true)
        set(v) = sp.edit().putBoolean(KEY_SELECT_ZOOM, v).apply()

    var waveSpeed: WaveSpeed
        get() = enumOr(KEY_WAVE_SPEED, WaveSpeed.NORMAL)
        set(v) = putEnum(KEY_WAVE_SPEED, v)

    var waveStrength: WaveStrength
        get() = enumOr(KEY_WAVE_STRENGTH, WaveStrength.NORMAL)
        set(v) = putEnum(KEY_WAVE_STRENGTH, v)

    var showHints: Boolean
        get() = sp.getBoolean(KEY_HINTS, true)
        set(v) = sp.edit().putBoolean(KEY_HINTS, v).apply()

    /** Aba atual: "ALL" (Todos), "FAV" (Favoritos) ou o nome de uma [Category]. */
    var tabId: String
        get() = sp.getString(KEY_TAB_ID, TAB_ALL) ?: TAB_ALL
        set(v) = sp.edit().putString(KEY_TAB_ID, v).apply()

    /** Abas que o usuário escondeu (Personalizar → Abas). */
    var hiddenTabs: Set<String>
        get() = sp.getStringSet(KEY_HIDDEN_TABS, emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet(KEY_HIDDEN_TABS, v).apply()

    var spacing: Spacing
        get() = enumOr(KEY_SPACING, Spacing.NORMAL)
        set(v) = putEnum(KEY_SPACING, v)

    var textSize: TextSize
        get() = enumOr(KEY_TEXT_SIZE, TextSize.MEDIUM)
        set(v) = putEnum(KEY_TEXT_SIZE, v)

    /** Colunas da grade com a tela em pé / deitada. 0 = automático. */
    var columnsPortrait: Int
        get() = sp.getInt(KEY_COLS_PORTRAIT, 0)
        set(v) = sp.edit().putInt(KEY_COLS_PORTRAIT, v).apply()

    var columnsLandscape: Int
        get() = sp.getInt(KEY_COLS_LANDSCAPE, 0)
        set(v) = sp.edit().putInt(KEY_COLS_LANDSCAPE, v).apply()

    var iconShape: IconShape
        get() = enumOr(KEY_SHAPE, IconShape.ORIGINAL)
        set(v) = putEnum(KEY_SHAPE, v)

    var ambient: Ambient
        get() = enumOr(KEY_AMBIENT, Ambient.APP)
        set(v) = putEnum(KEY_AMBIENT, v)

    enum class WaveColor(val label: String) { ACCENT("Cor de destaque"), MONTH("Cor do mês (como o XMB)"), WHITE("Branco") }

    var waveColor: WaveColor
        get() = enumOr(KEY_WAVE_COLOR, WaveColor.ACCENT)
        set(v) = putEnum(KEY_WAVE_COLOR, v)

    /** Fundo animado com ondas (estilo XMB). */
    var waves: Boolean
        get() = sp.getBoolean(KEY_WAVES, true)
        set(v) = sp.edit().putBoolean(KEY_WAVES, v).apply()

    /** Ondas a 60 quadros por segundo (mais suaves; gastam um pouco mais de bateria). */
    var waves60: Boolean
        get() = sp.getBoolean(KEY_WAVES60, false)
        set(v) = sp.edit().putBoolean(KEY_WAVES60, v).apply()

    var iconShadow: Boolean
        get() = sp.getBoolean(KEY_SHADOW, true)
        set(v) = sp.edit().putBoolean(KEY_SHADOW, v).apply()

    /** Fileira "Continuar" (últimos apps abertos) no topo da aba Todos. */
    var showContinue: Boolean
        get() = sp.getBoolean(KEY_CONTINUE, true)
        set(v) = sp.edit().putBoolean(KEY_CONTINUE, v).apply()

    var fullscreen: Boolean
        get() = sp.getBoolean(KEY_FULLSCREEN, false)
        set(v) = sp.edit().putBoolean(KEY_FULLSCREEN, v).apply()

    // Diagnóstico (não entram em "restaurar padrão")
    var showHud: Boolean
        get() = sp.getBoolean(KEY_HUD, false)
        set(v) = sp.edit().putBoolean(KEY_HUD, v).apply()

    var strictMode: Boolean
        get() = sp.getBoolean(KEY_STRICT, false)
        set(v) = sp.edit().putBoolean(KEY_STRICT, v).apply()

    /** O guia de controles já foi mostrado (primeira abertura). */
    var guideSeen: Boolean
        get() = sp.getBoolean(KEY_GUIDE, false)
        set(v) = sp.edit().putBoolean(KEY_GUIDE, v).apply()

    var watchdog: Boolean
        get() = sp.getBoolean(KEY_WATCHDOG, false)
        set(v) = sp.edit().putBoolean(KEY_WATCHDOG, v).apply()

    var animations: Boolean
        get() = sp.getBoolean(KEY_ANIM, true)
        set(v) = sp.edit().putBoolean(KEY_ANIM, v).apply()

    /** true = confirma com B (layout Nintendo); false = confirma com A (layout Xbox). */
    var confirmWithB: Boolean
        get() = sp.getBoolean(KEY_CONFIRM_B, false)
        set(v) = sp.edit().putBoolean(KEY_CONFIRM_B, v).apply()

    var wallpaperUri: String?
        get() = sp.getString(KEY_WALLPAPER, null)
        set(v) = sp.edit().apply { if (v == null) remove(KEY_WALLPAPER) else putString(KEY_WALLPAPER, v) }.apply()

    // ------------------------------------------------------------ Apps

    var pinned: List<String>
        get() = sp.getString(KEY_PINNED, "").orEmpty().split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString(KEY_PINNED, v.joinToString("\n")).apply()

    var hidden: Set<String>
        get() = sp.getStringSet(KEY_HIDDEN, emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet(KEY_HIDDEN, v).apply()

    fun isPinned(c: ComponentName) = c.flattenToString() in pinned

    fun togglePin(c: ComponentName) {
        val key = c.flattenToString()
        pinned = if (key in pinned) pinned - key else pinned + key
    }

    fun hide(c: ComponentName) {
        hidden = hidden + c.flattenToString()
        pinned = pinned - c.flattenToString()
    }

    /** Categoria escolhida pelo usuário para um app (null = automática). */
    fun categoryOverride(c: ComponentName): Category? =
        sp.getString("cat:" + c.flattenToString(), null)?.let { n -> Category.entries.firstOrNull { it.name == n } }

    fun setCategoryOverride(c: ComponentName, cat: Category?) {
        val k = c.flattenToString()
        sp.edit().apply {
            if (cat == null) remove("cat:$k") else putString("cat:$k", cat.name)
        }.apply()
    }

    // Correções "jogo ou app" da v1.5. Só são lidas uma vez, para virar categoria escolhida
    // (ver [finishLegacyMigration]); depois são apagadas.
    val legacyForcedGames: Set<String> get() = sp.getStringSet(KEY_FORCED_GAMES, emptySet())!!.toSet()
    val legacyForcedApps: Set<String> get() = sp.getStringSet(KEY_FORCED_APPS, emptySet())!!.toSet()

    /** Grava as correções antigas como categoria (sem sobrescrever escolhas novas) e as apaga. */
    fun finishLegacyMigration(converted: Map<String, Category>) {
        sp.edit().apply {
            for ((component, cat) in converted) {
                val k = "cat:$component"
                if (!sp.contains(k)) putString(k, cat.name)
            }
            remove(KEY_FORCED_GAMES)
            remove(KEY_FORCED_APPS)
        }.apply()
    }

    fun customLabel(c: ComponentName): String? = sp.getString("label:" + c.flattenToString(), null)

    fun setCustomLabel(c: ComponentName, label: String?) {
        val key = "label:" + c.flattenToString()
        sp.edit().apply { if (label.isNullOrBlank()) remove(key) else putString(key, label.trim()) }.apply()
    }

    fun launchCount(c: ComponentName) = sp.getInt("count:" + c.flattenToString(), 0)
    fun lastLaunch(c: ComponentName) = sp.getLong("last:" + c.flattenToString(), 0L)

    /** Lê todos os contadores de uso de uma vez (evita várias leituras durante a ordenação). */
    fun usageSnapshot(): Pair<Map<String, Int>, Map<String, Long>> {
        val counts = HashMap<String, Int>()
        val last = HashMap<String, Long>()
        for ((k, v) in sp.all) {
            when {
                k.startsWith("count:") && v is Int -> counts[k.substring(6)] = v
                k.startsWith("last:") && v is Long -> last[k.substring(5)] = v
            }
        }
        return counts to last
    }

    fun recordLaunch(c: ComponentName) {
        val k = c.flattenToString()
        sp.edit()
            .putInt("count:$k", launchCount(c) + 1)
            .putLong("last:$k", System.currentTimeMillis())
            .apply()
    }

    /** Apaga tudo (configurações, apps fixados/ocultos/renomeados, categorias, uso). */
    fun resetAll() {
        sp.edit().clear().apply()
    }

    /** Volta toda a aparência ao padrão (mantém fixados, ocultos, nomes, categorias e uso). */
    fun resetAppearance() {
        sp.edit().apply {
            listOf(KEY_ICON_SIZE, KEY_ACCENT, KEY_BACKGROUND, KEY_DIM, KEY_SORT, KEY_LABELS, KEY_HINTS,
                KEY_ANIM, KEY_CONFIRM_B, KEY_FULLSCREEN, KEY_SHAPE, KEY_AMBIENT, KEY_CONTINUE, KEY_SHADOW, KEY_WAVES, KEY_WAVES60, KEY_WAVE_COLOR,
                KEY_LABEL_MODE, KEY_SELECT_STYLE, KEY_SELECT_ZOOM, KEY_WAVE_SPEED, KEY_WAVE_STRENGTH,
                KEY_HIDDEN_TABS, KEY_TAB_ID, KEY_SPACING, KEY_TEXT_SIZE, KEY_COLS_PORTRAIT, KEY_COLS_LANDSCAPE,
            ).forEach(::remove)
        }.apply()
    }

    /** Apaga tudo que foi guardado sobre os apps de um pacote desinstalado. */
    fun forgetPackage(pkg: String) {
        val prefix = "$pkg/"
        pinned = pinned.filterNot { it.startsWith(prefix) }
        hidden = hidden.filterNot { it.startsWith(prefix) }.toSet()
        sp.edit().apply {
            sp.all.keys.filter { k ->
                listOf("label:", "cat:", "count:", "last:").any { k.startsWith(it + prefix) }
            }.forEach(::remove)
        }.apply()
    }

    /** Configurações em texto, para o relatório de diagnóstico (sem nomes de apps). */
    fun dump(): List<String> = sp.all.entries
        .filter { (k, _) -> !k.startsWith("count:") && !k.startsWith("last:") && !k.startsWith("label:") && !k.startsWith("cat:") }
        .sortedBy { it.key }
        .map { (k, v) -> if (v is Set<*>) "$k: ${v.size} itens" else if (k == KEY_WALLPAPER) "$k: definido" else if (k == KEY_PINNED) "$k: ${v.toString().lines().count { it.isNotBlank() }} itens" else "$k: $v" }

    // ------------------------------------------------------------ Util

    private inline fun <reified T : Enum<T>> enumOr(key: String, def: T): T =
        sp.getString(key, null)?.let { name -> enumValues<T>().firstOrNull { it.name == name } } ?: def

    private fun putEnum(key: String, v: Enum<*>) = sp.edit().putString(key, v.name).apply()

    companion object {
        private const val KEY_ICON_SIZE = "icon_size"
        private const val KEY_ACCENT = "accent"
        private const val KEY_BACKGROUND = "background"
        private const val KEY_DIM = "dim"
        private const val KEY_SORT = "sort"
        private const val KEY_LABELS = "show_labels"
        private const val KEY_LABEL_MODE = "label_mode"
        private const val KEY_SELECT_STYLE = "select_style"
        private const val KEY_SELECT_ZOOM = "select_zoom"
        private const val KEY_WAVE_SPEED = "wave_speed"
        private const val KEY_WAVE_STRENGTH = "wave_strength"
        private const val KEY_HINTS = "show_hints"
        private const val KEY_SPACING = "spacing2"
        const val TAB_ALL = "ALL"
        const val TAB_FAV = "FAV"
        private const val KEY_TAB_ID = "tab_id"
        private const val KEY_HIDDEN_TABS = "hidden_tabs"
        private const val KEY_FULLSCREEN = "fullscreen"
        private const val KEY_SHAPE = "icon_shape"
        private const val KEY_AMBIENT = "ambient"
        private const val KEY_CONTINUE = "show_continue"
        private const val KEY_SHADOW = "icon_shadow"
        private const val KEY_WAVES = "waves"
        private const val KEY_WAVES60 = "waves60"
        private const val KEY_WAVE_COLOR = "wave_color"
        private const val KEY_HUD = "diag_hud"
        private const val KEY_STRICT = "diag_strict"
        private const val KEY_WATCHDOG = "diag_watchdog"
        private const val KEY_GUIDE = "guide_seen"
        private const val KEY_FORCED_GAMES = "forced_games"
        private const val KEY_FORCED_APPS = "forced_apps"
        private const val KEY_TEXT_SIZE = "text_size"
        private const val KEY_COLS_PORTRAIT = "cols_portrait"
        private const val KEY_COLS_LANDSCAPE = "cols_landscape"
        private const val KEY_ANIM = "animations"
        private const val KEY_CONFIRM_B = "confirm_b"
        private const val KEY_WALLPAPER = "wallpaper_uri"
        private const val KEY_PINNED = "pinned"
        private const val KEY_HIDDEN = "hidden"
    }
}
