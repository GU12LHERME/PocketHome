package com.pockethome

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.AdapterView
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

/* Aparência: cores, grade, dicas, fundo animado e fundo dinâmico (separado do MainActivity). */

internal fun MainActivity.applyAppearance() {
    val accent = prefs.accent.color
    val bg = prefs.background
    // Um só fundo, na janela (menos sobreposição de pintura que fundo na janela + na tela).
    root.background = null
    backgroundDrawable.setColors(bg.top, bg.bottom)
    if (window.decorView.background !== backgroundDrawable) window.setBackgroundDrawable(backgroundDrawable)

    dim.setBackgroundColor(Color.argb(prefs.dim.alpha, 0, 0, 0))

    adapter.labelMode = prefs.labelMode
    adapter.selectZoom = prefs.selectZoom
    adapter.textDensity = resources.displayMetrics.density * resources.configuration.fontScale
    adapter.textSizeSp = prefs.textSize.sp
    adapter.refreshTextParams()
    adapter.accent = accent
    adapter.animations = prefs.animations
    adapter.shadow = wallpaper.visibility == View.VISIBLE
    val spacing = dp(prefs.spacing.dp.toFloat()).toInt()
    if (grid.verticalSpacing != spacing) grid.verticalSpacing = spacing
    // Seletor, abas e fileira Continuar só são refeitos se a cor ou o estilo de destaque mudou.
    // Antes eram refeitos a cada opção alterada e a borda do app selecionado "piscava"
    // (o seletor novo surgia esmaecendo do zero).
    val styleKey = "$accent|${prefs.selectStyle}"
    val styleChanged = styleKey != appliedStyleKey
    appliedStyleKey = styleKey
    if (styleChanged) grid.setSelector(selectorDrawable(accent))
    layoutGrid()

    // Dicas dos botões só em tela larga (ex.: RP6 deitado). Em pé não cabem e o uso é por toque.
    val wide = resources.configuration.screenWidthDp >= 600
    hints.removeAllViews()
    buildHints(hints)
    hints.visibility = if (prefs.showHints && wide) View.VISIBLE else View.GONE
    if (styleChanged) {
        buildTabs()
        buildContinue() // o cartão de seleção da fileira usa a cor de destaque
    }

    adapter.notifyDataSetChanged()
    applyAmbient()
    updateWaves()
    // Tamanho do ícone mudou: os bitmaps são refeitos no tamanho novo.
    if (loadedIconPx != 0 && loadedIconPx != iconPx()) loadApps()
}

internal fun MainActivity.iconPx() = dp(prefs.iconSize.dp.toFloat()).toInt()

/**
 * Grade: número de colunas escolhido (em pé / deitado) ou automático pelo tamanho do ícone.
 * As colunas dividem a largura toda, sem sobras nas laterais.
 */
internal fun MainActivity.layoutGrid() = grid.recomputeSpec()

/** Chamado pela AutoGridView durante a medição, com a largura útil e a orientação reais. */
internal fun MainActivity.applyGridSpec(width: Int, portrait: Boolean) {
    val metrics = resources.displayMetrics
    val spec = LayoutMath.gridSpec(
        width = width,
        screenHeight = (resources.configuration.screenHeightDp * metrics.density).toInt(),
        portrait = portrait,
        chosenCols = if (portrait) prefs.columnsPortrait else prefs.columnsLandscape,
        iconPx = iconPx(), density = metrics.density,
        textDensity = metrics.density * resources.configuration.fontScale,
    )
    val cols = spec.cols; val cell = spec.cell; val px = spec.iconPx
    val info = "${if (portrait) "em pé" else "deitado"}, largura ${width}px, $cols colunas × ${cell}px, ícone ${px}px"
    // Mesma grade de antes (ex.: mudou uma opção que não mexe na grade): nada a fazer.
    if (info == Diag.gridInfo && grid.numColumns == cols && grid.columnWidth == cell && adapter.iconPx == px) return
    Diag.layoutPasses++
    Diag.skippedPasses = grid.skippedPasses
    Diag.gridInfo = info
    Diag.log("Grade", info)
    if (grid.numColumns != cols) grid.numColumns = cols
    if (grid.columnWidth != cell) grid.columnWidth = cell
    if (adapter.iconPx != px) {
        adapter.iconPx = px
        adapter.notifyDataSetChanged()
    }
}

/**
 * Seletor em "cartão": brilho externo suave + fundo translúcido na cor de destaque e borda fina.
 * Criado novo para cada uso (drawables com estado não podem ser compartilhados entre views).
 */
internal fun MainActivity.selectorDrawable(accent: Int, style: Prefs.SelectStyle = prefs.selectStyle): StateListDrawable {
    fun tint(a: Int) = Color.argb(a, Color.red(accent), Color.green(accent), Color.blue(accent))
    fun card(fill: Int, glow: Int): android.graphics.drawable.LayerDrawable {
        val outer = GradientDrawable().apply { cornerRadius = dp(22f); setColor(tint(glow)) }
        val inner = GradientDrawable().apply {
            cornerRadius = dp(19f)
            setColor(tint(fill))
            setStroke(dp(2f).toInt(), tint(0xB3))
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(outer, inner)).apply {
            val i = dp(2.5f).toInt()
            setLayerInset(1, i, i, i, i)
        }
    }
    // Contorno: só a borda, sem fundo nem brilho.
    fun outline(alpha: Int) = GradientDrawable().apply {
        cornerRadius = dp(19f); setColor(Color.TRANSPARENT); setStroke(dp(2.5f).toInt(), tint(alpha))
    }
    val (pressed, focused) = when (style) {
        Prefs.SelectStyle.CARD -> card(0x55, 0x30) to card(0x30, 0x1C)
        Prefs.SelectStyle.OUTLINE -> outline(0xFF) to outline(0xE6)
        // Só aumentar: sem cartão; ao tocar, um fundo bem leve confirma o toque.
        Prefs.SelectStyle.ZOOM -> GradientDrawable().apply { cornerRadius = dp(19f); setColor(tint(0x26)) } to
            ColorDrawable(Color.TRANSPARENT)
    }
    return StateListDrawable().apply {
        setEnterFadeDuration(110)
        setExitFadeDuration(110)
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        addState(intArrayOf(android.R.attr.state_focused), focused)
        addState(intArrayOf(android.R.attr.state_selected), focused)
        addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
    }
}

/** Dicas em "chips" pequenos no rodapé: botão colorido + ação. Também funcionam pelo toque. */
internal fun MainActivity.buildHints(hints: LinearLayout) {
    val confirm = "A"
    val chips = listOf<Triple<String, String, () -> Unit>>(
        Triple(confirm, "Abrir") {
            if (grid.selectedItemPosition < 0) { grid.requestFocusFromTouch(); select(0) } else launch(grid.selectedItemPosition)
        },
        Triple("X", "Opções") { appMenu(grid.selectedItemPosition) },
        Triple("L1/R1", "Abas") { switchTab(+1) },
        Triple("START", "Menu") { launcherMenu() },
        Triple("SELECT", "Personalizar") { customizeMenu() },
    )
    chips.forEach { (button, action, onTap) ->
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = false
            background = getDrawable(R.drawable.chip_ripple)
            setPadding(dp(6f).toInt(), dp(2f).toInt(), dp(10f).toInt(), dp(2f).toInt())
            setOnClickListener { onTap() }
        }
        if (button == "START" || button == "SELECT") {
            chip.addView(ImageView(this).apply {
                setImageResource(if (button == "START") R.drawable.ic_btn_start else R.drawable.ic_btn_select)
                setPadding(dp(3f).toInt(), dp(3f).toInt(), dp(3f).toInt(), dp(3f).toInt())
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(buttonColor(button)) }
                contentDescription = button
            }, LinearLayout.LayoutParams(dp(18f).toInt(), dp(18f).toInt()))
        } else chip.addView(TextView(this).apply {
            text = button
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (button.length > 1) 8f else 10f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(18f).toInt()
            minHeight = dp(18f).toInt()
            val pad = if (button.length > 1) dp(5f).toInt() else 0
            setPadding(pad, 0, pad, 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(9f)
                setColor(buttonColor(button))
            }
        })
        chip.addView(TextView(this).apply {
            text = action
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(5f).toInt(), 0, 0, 0)
            isSingleLine = true
        })
        hints.addView(chip)
    }
}

/**
 * Ondas estilo XMB: visíveis se a opção estiver ligada; animando só com o launcher na tela,
 * animações ligadas, sem economia de bateria e com as animações do sistema ativas.
 */
internal fun MainActivity.updateWaves() {
    val on = prefs.waves
    waves.visibility = if (on) View.VISIBLE else View.GONE
    if (!on) { waves.running = false; return }
    val base = when (prefs.waveColor) {
        Prefs.WaveColor.ACCENT -> prefs.accent.color
        Prefs.WaveColor.WHITE -> Color.WHITE
        // Como o XMB do PS3: uma cor para cada mês do ano.
        Prefs.WaveColor.MONTH -> MainActivity.MONTH_COLORS[java.util.Calendar.getInstance().get(java.util.Calendar.MONTH)]
    }
    waves.color = Color.rgb(
        (Color.red(base) + 255) / 2, (Color.green(base) + 255) / 2, (Color.blue(base) + 255) / 2,
    )
    val power = getSystemService(android.os.PowerManager::class.java)
    val systemAnim = runCatching {
        android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE)
    }.getOrDefault(1f)
    waves.fps = if (prefs.waves60) 60 else 30
    waves.speed = prefs.waveSpeed.factor
    waves.intensity = prefs.waveStrength.factor
    waves.running = prefs.animations && !power.isPowerSaveMode && systemAnim > 0f && hasWindowFocusOrResumed()
}

internal fun MainActivity.hasWindowFocusOrResumed() = !isFinishing && lifecycleResumed

/** Aplica o modo do fundo dinâmico (desligado, cor do app ou do papel de parede). */
internal fun MainActivity.applyAmbient() {
    when (prefs.ambient) {
        Prefs.Ambient.OFF -> { ambient.visibility = View.GONE; return }
        Prefs.Ambient.WALLPAPER -> setAmbient(wallpaperColor ?: prefs.accent.color)
        Prefs.Ambient.APP -> setAmbient(adapter.itemOrNull(grid.selectedItemPosition)?.color ?: prefs.accent.color)
    }
    ambient.visibility = View.VISIBLE
}

/** Troca a cor do brilho com uma transição curta. */
internal fun MainActivity.setAmbient(target: Int) {
    if (ambient.background !== ambientDrawable) ambient.background = ambientDrawable
    if (target == ambientColor) return
    ambientAnim?.cancel()
    fun paint(c: Int) { ambientDrawable.color = c }
    if (!prefs.animations || ambientColor == Color.TRANSPARENT) {
        ambientColor = target; paint(target); return
    }
    ambientAnim = android.animation.ValueAnimator.ofArgb(ambientColor, target).apply {
        duration = 320
        addUpdateListener { paint(it.animatedValue as Int) }
        start()
    }
    ambientColor = target
}

/**
 * Desenha o launcher também atrás das barras do sistema (no Android 15+ já é assim).
 * Sem isso, no Android 13 do RP6 as barras ficavam com outra cor. O conteúdo continua
 * fora das barras pelo recuo (fitsSystemWindows) do layout.
 */
internal fun MainActivity.enableEdgeToEdge() {
    // Necessário até o Android 14 (no 15+ já é o padrão, por isso o aviso de "obsoleto").
    @Suppress("DEPRECATION")
    if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
    @Suppress("DEPRECATION")
    window.statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    window.navigationBarColor = Color.TRANSPARENT
    window.isNavigationBarContrastEnforced = false
    @Suppress("DEPRECATION")
    window.isStatusBarContrastEnforced = false
}

internal fun MainActivity.applyFullscreen() {
    val full = prefs.fullscreen
    if (Build.VERSION.SDK_INT >= 30) {
        window.insetsController?.let { c ->
            if (full) {
                c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                c.hide(android.view.WindowInsets.Type.systemBars())
            } else {
                c.show(android.view.WindowInsets.Type.systemBars())
            }
        }
    } else {
        @Suppress("DEPRECATION")
        val layout = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (full)
            layout or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        else layout
    }
}

internal fun MainActivity.updateHintsVisibility() {
    val wide = resources.configuration.screenWidthDp >= 600
    if (hints.childCount == 0) buildHints(hints)
    hints.visibility = if (prefs.showHints && wide) View.VISIBLE else View.GONE
}
