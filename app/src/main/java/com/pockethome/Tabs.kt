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

/* Barra de abas (categorias): montagem, troca, destaque deslizante e controle. */

internal fun MainActivity.tabLabel(id: String) = when (id) {
    Prefs.TAB_ALL -> "Todos"
    Prefs.TAB_FAV -> "Favoritos"
    else -> Category.entries.firstOrNull { it.name == id }?.label ?: id
}

/** Todos, Favoritos (se houver fixados) e as categorias que têm apps e não foram escondidas. */
internal fun MainActivity.availableTabs(): List<String> = buildList {
    val hiddenTabs = prefs.hiddenTabs
    add(Prefs.TAB_ALL)
    if ((tabCounts[Prefs.TAB_FAV] ?: 0) > 0 && Prefs.TAB_FAV !in hiddenTabs) add(Prefs.TAB_FAV)
    for (c in Category.entries) {
        if ((tabCounts[c.name] ?: 0) > 0 && c.name !in hiddenTabs) add(c.name)
    }
}

internal fun MainActivity.currentTab(): String = prefs.tabId.takeIf { it in availableTabs() } ?: Prefs.TAB_ALL

/** L1/R1 (ou tocar na aba): troca de aba, em ciclo. */
internal fun MainActivity.switchTab(direction: Int, keepTabsFocus: Boolean = false) {
    val list = availableTabs()
    val i = list.indexOf(currentTab())
    selectTab(list[(i + direction + list.size) % list.size], direction, keepTabsFocus)
}

/** Deslizou o dedo: troca de aba; na primeira/última aba a grade só volta ao lugar. */
internal fun MainActivity.swipeTab(direction: Int) {
    val list = availableTabs()
    val i = list.indexOf(currentTab())
    val next = i + direction
    if (next !in list.indices) {
        grid.animate().translationX(0f).alpha(1f).setDuration(160).start()
        return
    }
    selectTab(list[next], direction)
    if (!prefs.animations) { grid.translationX = 0f; grid.alpha = 1f }
}

internal fun MainActivity.selectTab(tab: String, direction: Int = 0, keepTabsFocus: Boolean = false) {
    val current = currentTab()
    if (tab == current) return
    val list = availableTabs()
    val dir = if (direction != 0) direction else (list.indexOf(tab) - list.indexOf(current)).coerceIn(-1, 1)
    prefs.tabId = tab
    if (prefs.waves && prefs.animations) waves.pulse()
    refreshGrid(null, takeFocus = !keepTabsFocus && !tabs.hasFocus())
    // A grade entra deslizando do lado da aba nova.
    grid.animate().cancel()
    if (!prefs.animations) {
        grid.translationX = 0f; grid.alpha = 1f
    } else {
        grid.translationX = dir * dp(40f)
        grid.alpha = 0f
        grid.animate().translationX(0f).alpha(1f).setDuration(180)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).withLayer().start()
    }
}

internal fun MainActivity.buildTabs() {
    tabs.removeAllViews()
    val accent = prefs.accent.color
    val current = currentTab()
    var selectedView: View? = null
    val views = ArrayList<TextView>()
    for (tab in availableTabs()) {
        val selected = tab == current
        val count = tabCounts[tab] ?: 0
        val label = android.text.SpannableStringBuilder(tabLabel(tab)).apply {
            // Número só na aba selecionada (com muitas abas os números poluem).
            if (allApps.isNotEmpty() && selected) {
                val start = length
                append("  $count")
                setSpan(android.text.style.ForegroundColorSpan(if (selected) 0xB3FFFFFF.toInt() else 0x80FFFFFF.toInt()),
                    start, length, 0)
                setSpan(android.text.style.RelativeSizeSpan(0.85f), start, length, 0)
            }
        }
        val v = TextView(this).apply {
            text = label
            setTextColor(if (selected) Color.WHITE else 0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = if (selected) android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            else android.graphics.Typeface.DEFAULT
            gravity = Gravity.CENTER
            isSingleLine = true
            isClickable = true
            isSelected = selected
            isFocusable = false
            setPadding(dp(14f).toInt(), 0, dp(14f).toInt(), 0)
            // O fundo da aba atual é o destaque deslizante (atrás); aqui só o efeito de toque.
            background = getDrawable(R.drawable.chip_ripple)
            setOnClickListener { selectTab(tab) }
        }
        if (selected) selectedView = v
        views += v
        tabs.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36f).toInt()).apply {
            marginEnd = dp(4f).toInt()
        })
    }
    fitTabs(views)
    // Com muitas abas, rola a barra para a aba atual ficar visível, e desliza o destaque até ela.
    val target = selectedView
    selectedTabView = target
    tabs.post {
        if (selectedTabView !== target) return@post
        moveTabIndicator(target)
        target?.let { v -> tabsScroll.smoothScrollTo((v.left - dp(48f).toInt()).coerceAtLeast(0), 0) }
    }
}

/**
 * Faz todas as abas caberem na barra: primeiro diminui o espaço em volta do texto
 * (de 14 até 6 dp) e, se ainda faltar, reduz um pouco a letra (até 12,5 sp). Antes a última
 * aba ficava cortada na borda. Se nem assim couber, a barra rola e a borda esmaece.
 */
internal fun MainActivity.fitTabs(views: List<TextView>) {
    val avail = tabsScroll.width - tabsScroll.paddingLeft - tabsScroll.paddingRight
    if (avail <= 0 || views.isEmpty()) return
    val text = views.sumOf { android.text.Layout.getDesiredWidth(it.text, it.paint).toDouble() }.toFloat()
    val fit = LayoutMath.tabFit(avail, text, views.size, resources.displayMetrics.density)
    views.forEach {
        if (fit.textScale < 1f) it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * fit.textScale)
        it.setPadding(fit.paddingPx, 0, fit.paddingPx, 0)
    }
}

/** Desliza (ou coloca direto, sem animações) o destaque até a aba [v]. */
internal fun MainActivity.moveTabIndicator(v: View?) {
    if (v == null || v.width == 0) { tabIndicator.visibility = View.INVISIBLE; return }
    val accent = prefs.accent.color
    val focused = tabs.hasFocus()
    tabIndicator.background = GradientDrawable().apply {
        cornerRadius = dp(18f)
        setColor(Color.argb(if (focused) 0x4D else 0x33, Color.red(accent), Color.green(accent), Color.blue(accent)))
        // Com o foco do controle na barra, o destaque ganha borda (como o cartão da grade).
        if (focused) setStroke(dp(2f).toInt(), accent)
    }
    val lp = tabIndicator.layoutParams
    val toX = v.left.toFloat()
    val toW = v.width
    indicatorAnim?.cancel()
    if (tabIndicator.visibility != View.VISIBLE || !prefs.animations || lp.width == 0) {
        tabIndicator.translationX = toX
        lp.width = toW; tabIndicator.layoutParams = lp
        tabIndicator.visibility = View.VISIBLE
        return
    }
    val fromX = tabIndicator.translationX
    val fromW = lp.width
    indicatorAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 220
        interpolator = android.view.animation.DecelerateInterpolator(1.5f)
        addUpdateListener {
            val f = it.animatedFraction
            tabIndicator.translationX = fromX + (toX - fromX) * f
            lp.width = (fromW + (toW - fromW) * f).toInt()
            tabIndicator.layoutParams = lp
        }
        start()
    }
}

/** Teclas com o foco na barra de abas. */
internal fun MainActivity.handleTabsKey(e: KeyEvent): Boolean {
    val confirm = KeyEvent.KEYCODE_BUTTON_A
    val cancel = KeyEvent.KEYCODE_BUTTON_B
    return when (e.keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> { onPress(e, repeat = true) { switchTab(-1, keepTabsFocus = true) }; true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { onPress(e, repeat = true) { switchTab(+1, keepTabsFocus = true) }; true }
        // ↓, A, B: volta para o app que estava selecionado (direto, sem a busca de foco do Android).
        KeyEvent.KEYCODE_DPAD_DOWN, confirm, cancel, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
            onPress(e) { focusContent() }; true
        }
        KeyEvent.KEYCODE_DPAD_UP -> true // já está no topo
        KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y -> true // sem app selecionado aqui
        else -> false // L1/R1, START, SELECT seguem normais
    }
}
