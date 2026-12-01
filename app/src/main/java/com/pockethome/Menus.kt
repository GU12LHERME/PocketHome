package com.pockethome

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View

/* Menus do launcher: menu principal, opções de cada app e Personalizar. */
internal fun MainActivity.appMenuFor(app: AppEntry, source: View?) {
    sheet.show(
        app.label,
        listOf(
            MenuSheet.Row(getString(R.string.open), icon = R.drawable.ic_m_open) { launchApp(app, source) },
            MenuSheet.Row(getString(if (app.pinned) R.string.unpin else R.string.pin), icon = R.drawable.ic_m_pin) {
                prefs.togglePin(app.component); loadApps()
            },
            MenuSheet.Row(getString(R.string.rename), icon = R.drawable.ic_m_edit) { renameDialog(app) },
            MenuSheet.Row("Categoria", value = app.category.label, submenu = true, icon = R.drawable.ic_m_category) {
                categoryDialog(app)
            },
            MenuSheet.Row(getString(R.string.hide), icon = R.drawable.ic_m_eyeoff) {
                prefs.hide(app.component); refreshGrid(null)
                toast(getString(R.string.hide_toast, app.label))
            },
            MenuSheet.Row(getString(R.string.app_info), icon = R.drawable.ic_m_info) { openAppInfo(app.component) },
            MenuSheet.Row(getString(R.string.uninstall), danger = true, icon = R.drawable.ic_m_delete) { uninstall(app.component) },
        ),
        subtitle = app.category.label + " · " + app.component.packageName,
    )
}

/** Escolher a categoria (gênero) de um app; "Automática" volta à detecção. */
internal fun MainActivity.categoryDialog(app: AppEntry) {
    val overridden = prefs.categoryOverride(app.component) != null
    val rows = mutableListOf(
        MenuSheet.Row("Automática (${app.autoCategory.label})", checked = !overridden) {
            prefs.setCategoryOverride(app.component, null); loadApps()
        }
    )
    Category.entries.forEach { c ->
        rows += MenuSheet.Row(c.label, checked = overridden && app.category == c) {
            prefs.setCategoryOverride(app.component, c); loadApps()
        }
    }
    sheet.show("Categoria de ${app.label}", rows,
        focus = if (overridden) Category.entries.indexOf(app.category) + 1 else 0)
}

/** Escolher quais abas aparecem. */
internal fun MainActivity.tabsDialog(index: Int) {
    val hidden = prefs.hiddenTabs.toMutableSet()
    val ids = listOf(Prefs.TAB_FAV) + Category.entries.map { it.name }
    sheet.show(
        getString(R.string.tabs_visible),
        ids.map { id ->
            MenuSheet.Row(tabLabel(id), value = (tabCounts[id] ?: 0).toString(), checked = id !in hidden, closeOnClick = false) { h ->
                if (id in hidden) hidden -= id else hidden += id
                h.setChecked(id !in hidden)
            }
        },
        subtitle = "Abas sem apps não aparecem. \"Todos\" sempre aparece.",
        footer = MenuSheet.Row(getString(R.string.done)) {
            prefs.hiddenTabs = hidden; refreshGrid(); sheet.back()
        },
    )
}

internal fun MainActivity.renameDialog(app: AppEntry) {
    sheet.input(
        getString(R.string.rename) + " " + app.originalLabel,
        prefs.customLabel(app.component) ?: app.originalLabel,
        getString(R.string.rename_hint),
    ) { text ->
        prefs.setCustomLabel(app.component, text.takeIf { it != app.originalLabel })
        loadApps()
    }
}

internal fun MainActivity.hiddenAppsDialog() {
    val apps = AppRepository.sortedByName(allApps)
    val hidden = prefs.hidden.toMutableSet()
    sheet.show(
        getString(R.string.hidden_apps),
        apps.map { app ->
            val key = app.component.flattenToString()
            MenuSheet.Row(app.label, checked = key in hidden, closeOnClick = false) { h ->
                if (key in hidden) hidden -= key else hidden += key
                h.setChecked(key in hidden)
            }
        },
        subtitle = getString(R.string.hidden_title),
        footer = MenuSheet.Row(getString(R.string.done)) {
            prefs.hidden = hidden
            prefs.pinned = prefs.pinned.filter { it !in hidden }
            loadApps()
        },
    )
}

internal fun MainActivity.launcherMenu(focus: Int = 1) {
    val hiddenCount = prefs.hidden.size
    val rows = buildList {
        add(MenuSheet.Row(getString(R.string.section_launcher), header = true))
        add(MenuSheet.Row(getString(R.string.customize), value = prefs.currentTheme()?.let { "Tema ${it.label}" },
            submenu = true, icon = R.drawable.ic_m_tune) { customizeMenu() })
        add(MenuSheet.Row(getString(R.string.hidden_apps), value = if (hiddenCount > 0) "$hiddenCount ocultos" else "Nenhum",
            submenu = true, icon = R.drawable.ic_m_eyeoff) { hiddenAppsDialog() })
        add(MenuSheet.Row(getString(R.string.refresh), icon = R.drawable.ic_m_refresh) { AppRepository.invalidate(null); loadApps() })
        add(MenuSheet.Row(getString(R.string.guide), submenu = true, icon = R.drawable.ic_m_gamepad) { showGuide(firstRun = false) })

        add(MenuSheet.Row(getString(R.string.section_system), header = true))
        add(MenuSheet.Row(getString(R.string.choose_home), icon = R.drawable.ic_m_home) {
            if (!startSafely(Intent(Settings.ACTION_HOME_SETTINGS))) startSafely(Intent(Settings.ACTION_SETTINGS))
        })
        add(MenuSheet.Row(getString(R.string.android_settings), icon = R.drawable.ic_settings) { startSafely(Intent(Settings.ACTION_SETTINGS)) })
        add(MenuSheet.Row(getString(R.string.advanced), value = if (Diag.hasCrash) "Erro salvo — ver" else getString(R.string.advanced_value),
            submenu = true, icon = R.drawable.ic_m_pulse) { diagnosticsMenu() })
        add(MenuSheet.Row(getString(R.string.reset), danger = true, submenu = true, icon = R.drawable.ic_m_reset) { resetDialog() })
    }
    sheet.show(getString(R.string.app_name), rows, focus = focus, subtitle = "Versão ${versionName()}", grid = true,
        reopen = { launcherMenu(it) })
}

internal fun MainActivity.versionName(): String =
    runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""

internal fun MainActivity.onOff(b: Boolean) = if (b) "Ligado" else "Desligado"

/** Grupos de Personalizar: cada um abre uma tela com as suas opções. */
internal enum class CustomSection(val title: Int, val icon: Int) {
    THEME(R.string.group_theme, R.drawable.ic_m_palette),
    BACKGROUND(R.string.group_background, R.drawable.ic_m_waves),
    ICONS(R.string.group_icons, R.drawable.ic_m_shape),
    GRID(R.string.group_grid, R.drawable.ic_m_grid),
    TABS(R.string.group_tabs, R.drawable.ic_m_tabs),
    CONTROLS(R.string.group_controls, R.drawable.ic_m_gamepad),
}

/** Personalizar: tela inicial com os grupos e um resumo do que está escolhido em cada um. */
internal fun MainActivity.waveColorShort() = when (prefs.waveColor) {
    Prefs.WaveColor.ACCENT -> "na cor de destaque"
    Prefs.WaveColor.MONTH -> "na cor do mês"
    Prefs.WaveColor.WHITE -> "brancas"
}

internal fun MainActivity.customizeMenu(focus: Int = 0) {
    val colsLabel = { n: Int -> if (n == 0) "auto" else "$n" }
    val shownTabs = Category.entries.count { it.name !in prefs.hiddenTabs && (tabCounts[it.name] ?: 0) > 0 }
    // Resumo curto (cabe numa linha do cartão) do que cada grupo controla de fato.
    fun summary(s: CustomSection): String = when (s) {
        CustomSection.THEME -> prefs.currentTheme()?.let { "Tema ${it.label}" }
            ?: "Destaque ${prefs.accent.label.lowercase()} · fundo ${prefs.background.label.lowercase()}"
        CustomSection.BACKGROUND -> {
            val wavesPart = if (!prefs.waves) "Sem ondas" else "Ondas ${waveColorShort()}"
            when {
                prefs.wallpaperUri != null -> "Papel de parede · $wavesPart"
                prefs.waves -> "$wavesPart · ${if (prefs.waves60) 60 else 30} fps"
                else -> wavesPart
            }
        }
        CustomSection.ICONS -> "${prefs.iconSize.label} · ${prefs.iconShape.label.lowercase()}" +
            when (prefs.labelMode) {
                Prefs.LabelMode.ALWAYS -> ""
                Prefs.LabelMode.SELECTED -> " · nome só no selecionado"
                Prefs.LabelMode.NEVER -> " · sem nomes"
            }
        CustomSection.GRID -> {
            val p = prefs.columnsPortrait; val l = prefs.columnsLandscape
            if (p == 0 && l == 0) "Colunas automáticas"
            else "Colunas: ${colsLabel(p)} em pé, ${colsLabel(l)} deitado"
        }
        CustomSection.TABS -> "$shownTabs abas · ${prefs.sort.label.lowercase()}"
        CustomSection.CONTROLS -> "Confirmar com ${confirmLabel()}"
    }
    val rows = CustomSection.entries.map { sec ->
        MenuSheet.Row(getString(sec.title), value = summary(sec), submenu = true, icon = sec.icon) { customizeSection(sec) }
    }
    sheet.show(getString(R.string.customize), rows, focus = focus, grid = true, reopen = { customizeMenu(it) })
}

/** As opções de um grupo de Personalizar. */
internal fun MainActivity.customizeSection(sec: CustomSection, focus: Int = 0, replace: Boolean = false) {
    val rows = mutableListOf<MenuSheet.Row>()
    /**
     * @param controlsOthers a opção mostra/esconde outras (ex.: sem ondas, some a cor das ondas):
     *   ao mudar, a tela é atualizada no lugar, com o foco na mesma opção.
     */
    fun toggleRow(
        text: String, icon: Int, get: () -> Boolean, value: String? = null,
        controlsOthers: Boolean = false, set: (Boolean) -> Unit,
    ) {
        val index = rows.size
        rows += MenuSheet.Row(text, value = value, toggle = get(), closeOnClick = false, icon = icon) { h ->
            set(!get()); applyAppearance()
            if (controlsOthers) customizeSection(sec, index, replace = true) else h.setToggle(get())
        }
    }
    fun <T> choiceRow(
        text: String, icon: Int, options: List<T>, current: T, label: (T) -> String,
        swatch: ((T) -> IntArray)? = null, set: (T) -> Unit,
    ) {
        val index = rows.size
        rows += MenuSheet.Row(text, value = label(current), submenu = true, icon = icon, swatch = swatch?.invoke(current)) {
            choose(text, options, current, label, index, swatch, set)
        }
    }
    val colsLabel = { n: Int -> if (n == 0) "Automático" else "$n" }

    when (sec) {
        CustomSection.THEME -> {
            val bg = prefs.background
            rows += MenuSheet.Row("Tema pronto", value = prefs.currentTheme()?.label ?: "Personalizado", submenu = true, icon = R.drawable.ic_m_palette,
                swatch = intArrayOf(bg.top, bg.bottom, prefs.accent.color)) { themesDialog(0) }
            choiceRow("Cor de destaque", R.drawable.ic_m_palette, Prefs.Accent.entries, prefs.accent, { it.label },
                swatch = { intArrayOf(it.color) }) { prefs.accent = it }
            choiceRow("Cor do fundo", R.drawable.ic_m_image, Prefs.Background.entries, prefs.background, { it.label },
                swatch = { intArrayOf(it.top, it.bottom) }) { prefs.background = it }
            // "Cor do papel de parede" só faz sentido com papel de parede.
            val ambients = Prefs.Ambient.entries.filter {
                it != Prefs.Ambient.WALLPAPER || prefs.wallpaperUri != null || prefs.ambient == it
            }
            choiceRow("Brilho no fundo", R.drawable.ic_m_glow, ambients, prefs.ambient, { it.label }) { prefs.ambient = it }
        }
        CustomSection.BACKGROUND -> {
            toggleRow("Ondas (estilo XMB)", R.drawable.ic_m_waves, { prefs.waves },
                value = if (prefs.waves && !prefs.animations) "Paradas: Animações desligadas" else null,
                controlsOthers = true) { prefs.waves = it }
            if (prefs.waves) {
                choiceRow("Cor das ondas", R.drawable.ic_m_palette, Prefs.WaveColor.entries, prefs.waveColor, { it.label }) { prefs.waveColor = it }
                choiceRow("Velocidade das ondas", R.drawable.ic_m_anim, Prefs.WaveSpeed.entries, prefs.waveSpeed, { it.label }) { prefs.waveSpeed = it }
                choiceRow("Intensidade das ondas", R.drawable.ic_m_glow, Prefs.WaveStrength.entries, prefs.waveStrength, { it.label }) { prefs.waveStrength = it }
                toggleRow("60 fps (mais suaves)", R.drawable.ic_m_anim, { prefs.waves60 },
                    value = "Gasta um pouco mais de bateria") { prefs.waves60 = it }
            }
            rows += MenuSheet.Row(getString(if (prefs.wallpaperUri == null) R.string.choose_wallpaper else R.string.change_wallpaper),
                icon = R.drawable.ic_m_image) { pickWallpaper() }
            if (prefs.wallpaperUri != null) {
                choiceRow("Escurecer o papel de parede", R.drawable.ic_m_dim, Prefs.Dim.entries, prefs.dim, { it.label }) { prefs.dim = it }
                rows += MenuSheet.Row(getString(R.string.remove_wallpaper), danger = true, closeOnClick = false, icon = R.drawable.ic_m_delete) {
                    removeWallpaper(); customizeSection(sec, 0, replace = true)
                }
            }
        }
        CustomSection.ICONS -> {
            choiceRow("Tamanho dos ícones", R.drawable.ic_m_grid, Prefs.IconSize.entries, prefs.iconSize, { it.label }) { prefs.iconSize = it }
            choiceRow("Formato dos ícones", R.drawable.ic_m_shape, Prefs.IconShape.entries, prefs.iconShape, { it.label }) {
                prefs.iconShape = it; loadApps()
            }
            toggleRow("Sombra nos ícones", R.drawable.ic_m_shadow, { prefs.iconShadow }) { prefs.iconShadow = it; loadApps() }
            choiceRow("Destaque do selecionado", R.drawable.ic_m_select, Prefs.SelectStyle.entries, prefs.selectStyle, { it.label }) {
                prefs.selectStyle = it
            }
            if (prefs.selectStyle != Prefs.SelectStyle.ZOOM) {
                toggleRow("Aumentar o selecionado", R.drawable.ic_m_zoom, { prefs.selectZoom }) { prefs.selectZoom = it }
            }
            choiceRow("Nomes dos apps", R.drawable.ic_m_label, Prefs.LabelMode.entries, prefs.labelMode, { it.label }) {
                prefs.labelMode = it
            }
            if (prefs.showLabels) {
                choiceRow("Tamanho dos nomes", R.drawable.ic_m_textsize, Prefs.TextSize.entries, prefs.textSize, { it.label }) { prefs.textSize = it }
            }
        }
        CustomSection.GRID -> {
            choiceRow("Colunas em pé", R.drawable.ic_m_columns, listOf(0, 2, 3, 4, 5, 6, 7, 8), prefs.columnsPortrait, colsLabel) { prefs.columnsPortrait = it }
            choiceRow("Colunas deitado", R.drawable.ic_m_columns, listOf(0, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14), prefs.columnsLandscape, colsLabel) { prefs.columnsLandscape = it }
            choiceRow("Espaço entre linhas", R.drawable.ic_m_spacing, Prefs.Spacing.entries, prefs.spacing, { it.label }) { prefs.spacing = it }
        }
        CustomSection.TABS -> {
            val shown = Category.entries.count { it.name !in prefs.hiddenTabs && (tabCounts[it.name] ?: 0) > 0 }
            rows += MenuSheet.Row(getString(R.string.tabs_visible), value = "$shown visíveis", submenu = true, icon = R.drawable.ic_m_tabs) { tabsDialog(0) }
            choiceRow("Ordenar apps", R.drawable.ic_m_sort, Prefs.Sort.entries, prefs.sort, { it.label }) { prefs.sort = it; refreshGrid(null) }
            toggleRow("Fileira Continuar", R.drawable.ic_m_recent, { prefs.showContinue },
                value = "Últimos apps abertos, na aba Todos") { prefs.showContinue = it; buildContinue() }
        }
        CustomSection.CONTROLS -> {
            rows += MenuSheet.Row("Botão de confirmar", value = confirmLabel(), closeOnClick = false, icon = R.drawable.ic_m_gamepad) { h ->
                prefs.confirmWithB = !prefs.confirmWithB; applyAppearance(); h.setValue(confirmLabel())
            }
            toggleRow("Dicas dos botões", R.drawable.ic_m_hint, { prefs.showHints },
                value = "Rodapé com os botões (só deitado)") { prefs.showHints = it }
            toggleRow("Tela cheia", R.drawable.ic_m_fullscreen, { prefs.fullscreen },
                value = "Esconde as barras do sistema") { prefs.fullscreen = it; applyFullscreen() }
            toggleRow("Animações", R.drawable.ic_m_anim, { prefs.animations },
                value = "Menus, seleção e ondas") { prefs.animations = it }
        }
    }
    sheet.show(getString(sec.title), rows, focus = focus, subtitle = sectionSubtitle(sec), grid = true,
        reopen = { customizeSection(sec, it) }, replace = replace)
}

/** Explicação curta de cada grupo de Personalizar (aparece abaixo do título). */
private fun sectionSubtitle(sec: CustomSection) = when (sec) {
    CustomSection.THEME -> "Escolha um tema pronto ou monte o seu com as cores avulsas"
    CustomSection.BACKGROUND -> "O que aparece atrás dos ícones"
    CustomSection.ICONS -> "Só o Tamanho dos ícones muda o tamanho; as outras opções não mexem na grade"
    CustomSection.GRID -> "Colunas definem quantos ícones cabem por fileira; o espaço só afasta as fileiras"
    CustomSection.TABS -> "Quais categorias aparecem e em que ordem os apps ficam"
    CustomSection.CONTROLS -> "Botões do controle e tela"
}

/** Temas prontos, com prévia do fundo e da cor de destaque. */
internal fun MainActivity.themesDialog(index: Int) {
    val current = prefs.currentTheme()
    val themes = Prefs.Theme.entries
    sheet.show(
        "Temas",
        themes.map { t ->
            MenuSheet.Row(t.label, value = t.background.label, checked = t == current,
                swatch = intArrayOf(t.background.top, t.background.bottom, t.accent.color)) {
                prefs.applyTheme(t); applyAppearance(); sheet.back()
            }
        },
        focus = themes.indexOf(current).coerceAtLeast(0),
        subtitle = "Cor do fundo, cor de destaque e brilho no fundo de uma vez. Dá para ajustar cada um depois.",
        grid = true,
    )
}

/** Restaurar: só a aparência, ou tudo como recém-instalado (com confirmação). */
internal fun MainActivity.resetDialog() {
    sheet.show(
        getString(R.string.reset),
        listOf(
            MenuSheet.Row("Restaurar só a aparência", icon = R.drawable.ic_m_palette) {
                resetAppearanceNow(); toast("Aparência restaurada"); sheet.back()
            },
            MenuSheet.Row("Restaurar tudo", danger = true, submenu = true, icon = R.drawable.ic_m_delete) {
                sheet.show(
                    "Apagar tudo?",
                    listOf(
                        MenuSheet.Row("Apagar tudo", danger = true, icon = R.drawable.ic_m_delete) { resetEverythingNow() },
                        MenuSheet.Row(getString(R.string.cancel)) { sheet.back() },
                    ),
                    focus = 1,
                    subtitle = "Volta o PocketHome ao estado de recém-instalado: apaga fixados, ocultos, nomes, " +
                        "categorias escolhidas, histórico de uso, papel de parede e todas as configurações. Não dá para desfazer.",
                )
            },
            MenuSheet.Row(getString(R.string.cancel)) { sheet.back() },
        ),
        subtitle = "Aparência: cores, fundo, papel de parede, ícones, grade, abas e controles. " +
            "Seus apps fixados, ocultos, nomes e categorias continuam.",
    )
}

internal fun MainActivity.resetAppearanceNow() {
    prefs.resetAppearance()
    if (prefs.wallpaperUri != null) removeWallpaper()
    applyAppearance()
    applyFullscreen()
    loadApps()
    Diag.log("Restaurar", "aparência")
}

internal fun MainActivity.resetEverythingNow() {
    releaseWallpaperPermission()
    prefs.resetAll()
    getSharedPreferences("icon_colors", android.content.Context.MODE_PRIVATE).edit().clear().apply()
    AppRepository.clearAll(this)
    wallpaperColor = null
    showWallpaper(null)
    stopHud(); hud.visibility = View.GONE
    Diag.applyStrictMode(false)
    Diag.setWatchdog(false) // a opção foi apagada, mas o vigia continuava rodando
    applyAppearance()
    applyFullscreen()
    loadApps()
    Diag.log("Restaurar", "tudo")
    toast("PocketHome restaurado")
}

internal fun MainActivity.confirmLabel() = if (prefs.confirmWithB) "B (Nintendo)" else "A (Xbox)"

internal fun <T> MainActivity.choose(
    title: String, options: List<T>, current: T, label: (T) -> String, index: Int,
    swatch: ((T) -> IntArray)? = null, set: (T) -> Unit,
) {
    sheet.show(
        title,
        options.map { opt ->
            MenuSheet.Row(label(opt), checked = opt == current, swatch = swatch?.invoke(opt)) {
                set(opt); applyAppearance(); sheet.back()
            }
        },
        focus = options.indexOf(current),
        // Cores e fundos ficam melhores como cartões com prévia.
        grid = swatch != null,
    )
}

/**
 * Guia de controles: aparece sozinho na primeira abertura e fica no menu principal.
 * Mostra como usar o launcher pelo controle e pelo toque.
 */
internal fun MainActivity.showGuide(firstRun: Boolean) {
    val c = if (prefs.confirmWithB) "B" else "A"
    val tips = listOf(
        Triple(R.drawable.ic_m_open, "$c abre o app", "Toque também abre"),
        Triple(R.drawable.ic_m_info, "X mostra as opções", "Fixar, renomear, categoria… (ou segure o dedo)"),
        Triple(R.drawable.ic_m_tabs, "L1 / R1 trocam de aba", "Ou deslize o dedo para o lado"),
        Triple(R.drawable.ic_m_sort, "↑ vai para as abas", "Na barra, ←/→ trocam e $c volta"),
        Triple(R.drawable.ic_m_columns, "L2 / R2 pulam uma tela", "Para listas longas"),
        Triple(R.drawable.ic_m_tune, "START abre o menu", "Ou toque na engrenagem"),
        Triple(R.drawable.ic_m_palette, "SELECT personaliza", "Temas, ícones, grade, fundo animado"),
        Triple(R.drawable.ic_m_recent, "Continuar", "Os últimos apps abertos ficam no topo de Todos"),
    )
    val done = { prefs.guideSeen = true }
    sheet.show(
        if (firstRun) "Bem-vindo ao PocketHome" else getString(R.string.guide),
        tips.map { (icon, title, sub) -> MenuSheet.Row(title, value = sub, icon = icon, closeOnClick = false) },
        subtitle = "Um resumo rápido. Este guia fica em Menu → ${getString(R.string.guide)}.",
        footer = MenuSheet.Row(if (firstRun) "Começar" else getString(R.string.close)) { done() },
        onCancel = done,
        grid = true,
    )
}
