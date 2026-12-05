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

/* Apps: carregar a lista, grade, fileira Continuar, destaque e abrir/opções de um app. */

internal fun MainActivity.buttonColor(button: String) = when (button) {
    "A" -> 0xFF43A047.toInt()
    "B" -> 0xFFE53935.toInt()
    "X" -> 0xFF1E88E5.toInt()
    "Y" -> 0xFFFDD835.toInt()
    else -> 0x66FFFFFF
}

/** Aumenta levemente o app selecionado e devolve o anterior ao tamanho normal. */
internal fun MainActivity.highlight(pos: Int) {
    val old = adapter.selected
    adapter.selected = pos
    setHighlighted(old, false)
    if (adapter.highlightActive) {
        setHighlighted(pos, true)
        adapter.itemOrNull(pos)?.let { if (prefs.ambient == Prefs.Ambient.APP) setAmbient(it.color) }
    }
}

/** Liga/desliga o destaque (nome branco + ícone maior) de uma célula visível. */
internal fun MainActivity.setHighlighted(pos: Int, on: Boolean) {
    val cell = grid.getChildAt(pos - grid.firstVisiblePosition) ?: return
    adapter.updateIconGlow(cell, pos, on)
    cell.findViewById<TextView>(R.id.label)?.let {
        it.setTextColor(if (on) Color.WHITE else 0xD9FFFFFF.toInt())
        it.visibility = adapter.labelVisibility(on)
    }
    val box = cell.findViewById<View>(R.id.icon)?.parent as? View ?: return
    val scale = if (on && prefs.selectZoom) AppAdapter.SELECTED_SCALE else 1f
    if (prefs.animations) box.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
    else { box.scaleX = scale; box.scaleY = scale }
}

internal data class ContinueSpec(
    val apps: List<AppEntry>,
    val accent: Int, val glow: Boolean, val iconPx: Int,
)

/** Fileira com os últimos apps abertos, só na aba Todos. Navegável pelo controle (direcional para cima). */
internal fun MainActivity.buildContinue() {
    val recents = if (prefs.showContinue && currentTab() == Prefs.TAB_ALL) AppRepository.recent(allApps, prefs, 8) else emptyList()
    val accent = prefs.accent.color
    val useGlow = prefs.selectStyle == Prefs.SelectStyle.ICON_GLOW
    val zoom = loadedIconPx
    val signature = ContinueSpec(recents, accent, useGlow, zoom)
    if (continueSpec == signature) return
    continueSpec = signature
    val previousFocus = (currentFocus?.tag as? AppEntry)?.component
    val wasVisible = continueRow.visibility == View.VISIBLE
    continueItems.removeAllViews()
    continueRow.visibility = if (recents.isEmpty()) View.GONE else View.VISIBLE
    val size = dp(44f).toInt()
    for (app in recents) {
        val cell = android.widget.FrameLayout(this).apply {
            tag = app
            isFocusable = true
            isClickable = true
            background = selectorDrawable(accent)
            setPadding(dp(8f).toInt(), dp(6f).toInt(), dp(8f).toInt(), dp(6f).toInt())
            contentDescription = app.label
            setOnClickListener { launchApp(app, this) }
            setOnLongClickListener { appMenuFor(app, this); true }
            clipToPadding = false
            val ratio = if (loadedIconPx > 0) app.icon.width.toFloat() / loadedIconPx else 1f
            val view = (size * ratio).toInt()
            val m = -(view - size) / 2
            val image = ImageView(this@buildContinue).apply { setImageBitmap(app.icon) }
            addView(image, android.widget.FrameLayout.LayoutParams(view, view).apply { setMargins(m, m, m, m) })
            val halo = if (useGlow) FocusHalo(this, image) else null
            setOnFocusChangeListener { _, has ->
                halo?.show(if (has) app.haloSource else null)
                if (has && prefs.ambient == Prefs.Ambient.APP) setAmbient(app.color)
            }
        }
        continueItems.addView(cell)
    }
    if (previousFocus != null) {
        val restored = (0 until continueItems.childCount).asSequence().map(continueItems::getChildAt)
            .firstOrNull { (it.tag as? AppEntry)?.component == previousFocus }
        if (restored == null || !restored.requestFocus()) grid.requestFocus()
    }
    if (wasVisible != (continueRow.visibility == View.VISIBLE)) Diag.log("Continuar", if (recents.isEmpty()) "oculta" else "${recents.size} apps")
}

internal fun MainActivity.select(pos: Int, takeFocus: Boolean = true) {
    if (adapter.count == 0) return
    grid.setSelection(pos.coerceIn(0, adapter.count - 1))
    if (takeFocus) grid.requestFocus()
}

/** Leva o foco para o conteúdo: fileira Continuar (se houver) ou grade. */
internal fun MainActivity.focusContent() {
    if (continueRow.visibility == View.VISIBLE && continueItems.childCount > 0) continueItems.getChildAt(0).requestFocus()
    else grid.requestFocus()
}

internal fun MainActivity.loadApps() {
    if (isDestroyed || isFinishing) return
    if (loading) { reloadPending = true; return }
    main.removeCallbacks(refreshPackages)
    loading = true
    dirty = false
    val px = iconPx()
    val previous = allApps
    val clearCache = clearIconCachePending
    clearIconCachePending = false
    worker.execute {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val apps = runCatching {
            if (clearCache) AppRepository.clearAll(this)
            AppRepository.queryAll(this, prefs, px)
        }.onFailure { Diag.error("Apps", "falha ao listar apps", it) }
            .getOrDefault(previous)
        Diag.lastLoadMs = android.os.SystemClock.elapsedRealtime() - t0
        Diag.lastLoadApps = apps.size
        Diag.log("Apps", "${apps.size} apps carregados em ${Diag.lastLoadMs} ms (${Diag.cacheLine()})")
        adapter.warmLabels(apps.map { it.label })
        main.post {
            if (isDestroyed || isFinishing) return@post
            loading = false
            val forceGrid = adapter.placeholders != 0 || loadedIconPx != px
            adapter.placeholders = 0
            loadedIconPx = px
            adapter.renderPx = px
            if (Diag.tAppsLoaded == 0L) Diag.tAppsLoaded = android.os.SystemClock.elapsedRealtime() - Diag.appStart
            allApps = apps
            refreshAppMetadata(forceGrid)
            if (reloadPending) { reloadPending = false; loadApps() }
        }
    }
}

internal fun MainActivity.refreshGrid(
    keep: ComponentName? = adapter.itemOrNull(grid.selectedItemPosition)?.component,
    takeFocus: Boolean = !tabs.hasFocus() && !continueItems.hasFocus(),
    force: Boolean = false,
) {
    tabCounts = AppRepository.counts(allApps, prefs.hidden)
    val tab = currentTab()
    val visible = AppRepository.visible(allApps, prefs, tab)
    val changed = adapter.submit(visible, force)
    empty.setText(R.string.loading_empty)
    empty.visibility = if (visible.isEmpty() && allApps.isNotEmpty()) View.VISIBLE else View.GONE
    buildTabs()
    buildContinue()
    applyAmbient()
    if (visible.isNotEmpty()) {
        val target = adapter.indexOf(keep).takeIf { it >= 0 } ?: 0
        if (changed || target != grid.selectedItemPosition) select(target, takeFocus)
        else if (takeFocus) grid.requestFocus()
    }
}

/** Mudanças feitas no menu não precisam consultar o PackageManager nem reconstruir ícones. */
internal fun MainActivity.refreshAppMetadata(forceGrid: Boolean = false) {
    val pins = prefs.pinned.toSet()
    allApps = allApps.map { app ->
        val pinned = app.component.flattenToString() in pins
        val label = prefs.customLabel(app.component) ?: app.originalLabel
        val category = prefs.categoryOverride(app.component) ?: app.autoCategory
        if (label == app.label && pinned == app.pinned && category == app.category) app
        else app.copy(label = label, pinned = pinned, category = category)
    }
    refreshGrid(force = forceGrid)
}

internal fun MainActivity.launch(pos: Int) {
    val app = adapter.itemOrNull(pos) ?: return
    launchApp(app, grid.getChildAt(pos - grid.firstVisiblePosition))
}

/** Abre o app; com animações ligadas, a tela cresce a partir do ícone. */
internal fun MainActivity.launchApp(app: AppEntry, source: View?) {
    val intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(app.component)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    val options = if (prefs.animations && source != null && source.width > 0)
        android.app.ActivityOptions.makeScaleUpAnimation(source, 0, 0, source.width, source.height).toBundle()
    else null
    try {
        startActivity(intent, options)
        prefs.recordLaunch(app.component)
        orderDirty = true
    } catch (e: Exception) {
        Diag.error("Abrir", "falha ao abrir ${app.component.packageName}", e)
        toast(getString(R.string.cant_open, app.label))
        AppRepository.invalidate(app.component.packageName)
        loadApps()
    }
}

internal fun MainActivity.appMenu(pos: Int) {
    val app = adapter.itemOrNull(pos) ?: return
    appMenuFor(app, grid.getChildAt(pos - grid.firstVisiblePosition))
}

internal fun MainActivity.openAppInfo(component: ComponentName) = startSafely(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", component.packageName, null))
)

internal fun MainActivity.uninstall(component: ComponentName) = startSafely(
    Intent(Intent.ACTION_DELETE, Uri.fromParts("package", component.packageName, null))
)
