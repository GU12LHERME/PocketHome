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
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.AdapterView
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var adapter: AppAdapter

    private lateinit var root: View
    private lateinit var grid: GridView
    private lateinit var wallpaper: ImageView
    private lateinit var dim: View
    private lateinit var empty: TextView
    private lateinit var clockBox: View
    private lateinit var hintsInline: LinearLayout
    private lateinit var hintsRow: LinearLayout
    private lateinit var hintsScroll: View
    private lateinit var sheet: MenuSheet
    private lateinit var battery: TextView

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var allApps: List<AppEntry> = emptyList()
    private var loading = false
    private var reloadPending = false
    private var dirty = true
    private var orderDirty = false

    // ================================================================ Ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        sheet = MenuSheet(this, prefs)

        root = findViewById(R.id.root)
        grid = findViewById(R.id.grid)
        wallpaper = findViewById(R.id.wallpaper)
        dim = findViewById(R.id.dim)
        empty = findViewById(R.id.empty)
        clockBox = findViewById(R.id.clock_box)
        hintsInline = findViewById(R.id.hints_inline)
        hintsRow = findViewById(R.id.hints_row)
        hintsScroll = findViewById(R.id.hints_scroll)
        battery = findViewById(R.id.battery)
        // Toque: engrenagem abre o menu; tocar e segurar abre direto a personalização.
        findViewById<View>(R.id.settings).apply {
            setOnClickListener { launcherMenu() }
            setOnLongClickListener { customizeMenu(); true }
        }

        val locale = Locale.getDefault()
        findViewById<TextClock>(R.id.time).apply { format12Hour = "h:mm"; format24Hour = "HH:mm" }
        findViewById<TextClock>(R.id.date).apply {
            val pattern = DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM")
            format12Hour = pattern; format24Hour = pattern
        }

        adapter = AppAdapter(this)
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> launch(pos) }
        grid.setOnItemLongClickListener { _, _, pos, _ -> appMenu(pos); true }
        grid.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) = highlight(pos)
            override fun onNothingSelected(parent: AdapterView<*>?) = highlight(-1)
        }

        // Botão Voltar não faz nada na tela inicial (Android 13+ usa este callback).
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {}
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packageReceiver, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(packageReceiver, filter)

        applyAppearance()
        loadWallpaper()
    }

    override fun onResume() {
        super.onResume()
        applyFullscreen()
        registerBattery()
        // Recarrega só se algo mudou (app instalado/removido, ou um app aberto mudou a ordem por uso).
        if (dirty || (orderDirty && prefs.sort != Prefs.Sort.ALPHA)) loadApps()
        orderDirty = false
    }

    override fun onPause() {
        runCatching { unregisterReceiver(batteryReceiver) }
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(packageReceiver) }
        sheet.dismiss()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen()
    }

    /** Apertou Home já estando no launcher: fecha menus e volta ao primeiro app. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sheet.dismiss()
        if (adapter.count > 0) {
            grid.setSelection(0)
            grid.requestFocus()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {}

    /** Girou a tela: refaz o cabeçalho (dicas na linha ou embaixo) e as colunas. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        sheet.dismiss()
        applyAppearance()
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            AppRepository.invalidate(intent.data?.schemeSpecificPart)
            dirty = true
            if (hasWindowFocus()) loadApps()
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateBattery(intent)
    }

    private fun registerBattery() {
        val sticky = if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        sticky?.let(::updateBattery)
    }

    private fun updateBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        battery.text = "${level * 100 / scale}%"
        battery.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (charging) R.drawable.ic_bolt else R.drawable.ic_battery, 0, 0, 0
        )
    }

    // ================================================================ Aparência

    private fun applyAppearance() {
        val accent = prefs.accent.color
        val bg = prefs.background
        val bgDrawable = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(bg.top, bg.bottom))
        root.background = bgDrawable
        window.setBackgroundDrawable(ColorDrawable(bg.bottom))

        dim.setBackgroundColor(Color.argb(prefs.dim.alpha, 0, 0, 0))

        adapter.iconSizeDp = prefs.iconSize.dp
        adapter.showLabels = prefs.showLabels
        adapter.accent = accent
        adapter.animations = prefs.animations
        grid.columnWidth = adapter.cellWidthPx
        grid.setSelector(selectorDrawable(accent))

        clockBox.visibility = if (prefs.showClock) View.VISIBLE else View.INVISIBLE
        battery.visibility = if (prefs.showClock) View.VISIBLE else View.GONE
        // Tela larga: dicas na linha do relógio. Tela estreita (celular em pé): numa linha própria.
        val wide = resources.configuration.screenWidthDp >= 700
        val target = if (wide) hintsInline else hintsRow
        hintsInline.removeAllViews(); hintsRow.removeAllViews()
        buildHints(target)
        hintsInline.visibility = if (prefs.showHints && wide) View.VISIBLE else View.GONE
        hintsScroll.visibility = if (prefs.showHints && !wide) View.VISIBLE else View.GONE

        adapter.notifyDataSetChanged()
        applyFullscreen()
    }

    private fun selectorDrawable(accent: Int): StateListDrawable {
        fun shape(fillAlpha: Int) = GradientDrawable().apply {
            cornerRadius = dp(18f)
            setColor(Color.argb(fillAlpha, Color.red(accent), Color.green(accent), Color.blue(accent)))
            setStroke(dp(3f).toInt(), accent)
        }
        return StateListDrawable().apply {
            setEnterFadeDuration(90)
            setExitFadeDuration(90)
            addState(intArrayOf(android.R.attr.state_pressed), shape(0x66))
            addState(intArrayOf(android.R.attr.state_focused), shape(0x38))
            addState(intArrayOf(android.R.attr.state_selected), shape(0x38))
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    /** Dicas em "chips": botão colorido + ação. Cada chip também funciona pelo toque. */
    private fun buildHints(hints: LinearLayout) {
        val confirm = if (prefs.confirmWithB) "B" else "A"
        val chips = listOf<Triple<String, String, () -> Unit>>(
            Triple(confirm, "Abrir") { launch(grid.selectedItemPosition) },
            Triple("X", "Opções") { appMenu(grid.selectedItemPosition) },
            Triple("START", "Menu") { launcherMenu() },
            Triple("SELECT", "Personalizar") { customizeMenu() },
        )
        chips.forEachIndexed { i, (button, action, onTap) ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = false
                background = getDrawable(R.drawable.chip_ripple)
                setPadding(dp(6f).toInt(), dp(4f).toInt(), dp(8f).toInt(), dp(4f).toInt())
                setOnClickListener { onTap() }
            }
            chip.addView(TextView(this).apply {
                text = button
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (button.length > 1) 9f else 11f)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = dp(20f).toInt()
                minHeight = dp(20f).toInt()
                val pad = if (button.length > 1) dp(6f).toInt() else 0
                setPadding(pad, 0, pad, 0)
                background = GradientDrawable().apply {
                    cornerRadius = dp(10f)
                    setColor(buttonColor(button))
                }
            })
            chip.addView(TextView(this).apply {
                text = action
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6f).toInt(), 0, 0, 0)
                isSingleLine = true
            })
            hints.addView(chip)
        }
    }

    private fun buttonColor(button: String) = when (button) {
        "A" -> 0xFF43A047.toInt()
        "B" -> 0xFFE53935.toInt()
        "X" -> 0xFF1E88E5.toInt()
        "Y" -> 0xFFFDD835.toInt()
        else -> 0x66FFFFFF
    }

    private fun applyFullscreen() {
        val full = prefs.fullscreen
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let { c ->
                if (full) {
                    c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    c.hide(WindowInsets.Type.systemBars())
                } else {
                    c.show(WindowInsets.Type.systemBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (full)
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            else 0
        }
    }

    /** Aumenta levemente o app selecionado e devolve o anterior ao tamanho normal. */
    private fun highlight(pos: Int) {
        val old = adapter.selected
        adapter.selected = pos
        if (!prefs.animations) return
        grid.getChildAt(old - grid.firstVisiblePosition)?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
        grid.getChildAt(pos - grid.firstVisiblePosition)?.animate()
            ?.scaleX(AppAdapter.SELECTED_SCALE)?.scaleY(AppAdapter.SELECTED_SCALE)?.setDuration(120)?.start()
    }

    // ================================================================ Controles

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val confirm = if (prefs.confirmWithB) KeyEvent.KEYCODE_BUTTON_B else KeyEvent.KEYCODE_BUTTON_A
        val cancel = if (prefs.confirmWithB) KeyEvent.KEYCODE_BUTTON_A else KeyEvent.KEYCODE_BUTTON_B
        val handled = when (event.keyCode) {
            confirm -> { onPress(event) { launch(grid.selectedItemPosition) }; true }
            cancel -> true // já estamos no início
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y -> { onPress(event) { appMenu(grid.selectedItemPosition) }; true }
            KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_MENU -> { onPress(event) { launcherMenu() }; true }
            KeyEvent.KEYCODE_BUTTON_SELECT -> { onPress(event) { customizeMenu() }; true }
            KeyEvent.KEYCODE_BUTTON_L1 -> { onPress(event, repeat = true) { pageJump(-1) }; true }
            KeyEvent.KEYCODE_BUTTON_R1 -> { onPress(event, repeat = true) { pageJump(+1) }; true }
            KeyEvent.KEYCODE_BUTTON_L2 -> { onPress(event, repeat = true) { letterJump(-1) }; true }
            KeyEvent.KEYCODE_BUTTON_R2 -> { onPress(event, repeat = true) { letterJump(+1) }; true }
            else -> false
        }
        return handled || super.dispatchKeyEvent(event)
    }

    private inline fun onPress(event: KeyEvent, repeat: Boolean = false, action: () -> Unit) {
        if (event.action == KeyEvent.ACTION_DOWN && (repeat || event.repeatCount == 0)) action()
    }

    private fun select(pos: Int) {
        if (adapter.count == 0) return
        grid.setSelection(pos.coerceIn(0, adapter.count - 1))
        grid.requestFocus()
    }

    /** L1/R1: pula uma tela inteira de ícones. */
    private fun pageJump(direction: Int) {
        val cols = grid.numColumns.coerceAtLeast(1)
        val rows = (grid.childCount / cols).coerceAtLeast(1)
        select(grid.selectedItemPosition.coerceAtLeast(0) + direction * cols * rows)
    }

    /** L2/R2: pula para a próxima/anterior letra inicial. */
    private fun letterJump(direction: Int) {
        if (adapter.count == 0) return
        fun letter(i: Int) = adapter.itemOrNull(i)?.label?.firstOrNull()?.uppercaseChar() ?: ' '
        var i = grid.selectedItemPosition.coerceAtLeast(0)
        val current = letter(i)
        if (direction > 0) {
            while (i < adapter.count - 1 && letter(i) == current) i++
        } else {
            while (i > 0 && letter(i) == current) i--
            val target = letter(i)
            while (i > 0 && letter(i - 1) == target) i--
        }
        select(i)
    }

    // ================================================================ Apps

    private fun loadApps() {
        if (loading) { reloadPending = true; return }
        loading = true
        dirty = false
        worker.execute {
            val apps = AppRepository.queryAll(this, prefs)
            main.post {
                loading = false
                allApps = apps
                refreshGrid()
                if (reloadPending) { reloadPending = false; loadApps() }
            }
        }
    }

    private fun refreshGrid(keep: ComponentName? = adapter.itemOrNull(grid.selectedItemPosition)?.component) {
        val visible = AppRepository.visible(allApps, prefs)
        adapter.submit(visible)
        empty.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        if (visible.isNotEmpty()) select(adapter.indexOf(keep).takeIf { it >= 0 } ?: 0)
    }

    private fun launch(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            startActivity(intent)
            prefs.recordLaunch(app.component)
            orderDirty = true
        } catch (e: Exception) {
            toast(getString(R.string.cant_open, app.label))
            AppRepository.invalidate(app.component.packageName)
            loadApps()
        }
    }

    private fun appMenu(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        sheet.show(
            app.label,
            listOf(
                MenuSheet.Row(getString(R.string.open)) { launch(pos) },
                MenuSheet.Row(getString(if (app.pinned) R.string.unpin else R.string.pin)) {
                    prefs.togglePin(app.component); loadApps()
                },
                MenuSheet.Row(getString(R.string.rename)) { renameDialog(app) },
                MenuSheet.Row(getString(R.string.hide)) {
                    prefs.hide(app.component); refreshGrid(null)
                    toast(getString(R.string.hide_toast, app.label))
                },
                MenuSheet.Row(getString(R.string.app_info)) { openAppInfo(app.component) },
                MenuSheet.Row(getString(R.string.uninstall), danger = true) { uninstall(app.component) },
            ),
            subtitle = app.component.packageName,
        )
    }

    private fun renameDialog(app: AppEntry) {
        sheet.input(
            getString(R.string.rename) + " " + app.originalLabel,
            prefs.customLabel(app.component) ?: app.originalLabel,
            getString(R.string.rename_hint),
        ) { text ->
            prefs.setCustomLabel(app.component, text.takeIf { it != app.originalLabel })
            loadApps()
        }
    }

    private fun hiddenAppsDialog() {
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

    private fun openAppInfo(component: ComponentName) = startSafely(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", component.packageName, null))
    )

    private fun uninstall(component: ComponentName) = startSafely(
        Intent(Intent.ACTION_DELETE, Uri.fromParts("package", component.packageName, null))
    )

    // ================================================================ Menus

    private fun launcherMenu() {
        val hiddenCount = prefs.hidden.size
        val rows = buildList {
            add(MenuSheet.Row(getString(R.string.customize), submenu = true) { customizeMenu() })
            add(MenuSheet.Row(getString(R.string.choose_wallpaper)) { pickWallpaper() })
            if (prefs.wallpaperUri != null) add(MenuSheet.Row(getString(R.string.remove_wallpaper)) { removeWallpaper() })
            add(MenuSheet.Row(getString(R.string.hidden_apps), value = hiddenCount.takeIf { it > 0 }?.toString(), submenu = true) {
                hiddenAppsDialog()
            })
            add(MenuSheet.Row(getString(R.string.refresh)) { AppRepository.invalidate(null); loadApps() })
            add(MenuSheet.Row(getString(R.string.choose_home)) {
                if (!startSafely(Intent(Settings.ACTION_HOME_SETTINGS))) startSafely(Intent(Settings.ACTION_SETTINGS))
            })
            add(MenuSheet.Row(getString(R.string.android_settings)) { startSafely(Intent(Settings.ACTION_SETTINGS)) })
        }
        sheet.show(getString(R.string.app_name), rows, subtitle = "Versão ${versionName()}")
    }

    private fun versionName(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""

    private fun onOff(b: Boolean) = if (b) "Ligado" else "Desligado"

    /** Personalização: opções liga/desliga mudam na hora sem fechar; listas abrem um submenu. */
    private fun customizeMenu(focus: Int = 0) {
        fun toggleRow(text: String, get: () -> Boolean, set: (Boolean) -> Unit) =
            MenuSheet.Row(text, value = onOff(get()), closeOnClick = false) { h ->
                set(!get()); applyAppearance(); h.setValue(onOff(get()))
            }

        val rows = mutableListOf<MenuSheet.Row>()
        fun <T> choiceRow(text: String, options: List<T>, current: T, label: (T) -> String, set: (T) -> Unit) {
            val index = rows.size
            rows += MenuSheet.Row(text, value = label(current), submenu = true) {
                choose(text, options, current, label, index, set)
            }
        }

        choiceRow("Tamanho dos ícones", Prefs.IconSize.entries, prefs.iconSize, { it.label }) { prefs.iconSize = it }
        choiceRow("Cor de destaque", Prefs.Accent.entries, prefs.accent, { it.label }) { prefs.accent = it }
        choiceRow("Fundo", Prefs.Background.entries, prefs.background, { it.label }) { prefs.background = it }
        choiceRow("Escurecer papel de parede", Prefs.Dim.entries, prefs.dim, { it.label }) { prefs.dim = it }
        choiceRow("Ordenar apps", Prefs.Sort.entries, prefs.sort, { it.label }) { prefs.sort = it; refreshGrid(null) }
        rows += toggleRow("Nomes dos apps", { prefs.showLabels }) { prefs.showLabels = it }
        rows += toggleRow("Relógio e bateria", { prefs.showClock }) { prefs.showClock = it }
        rows += toggleRow("Dicas dos botões", { prefs.showHints }) { prefs.showHints = it }
        rows += toggleRow("Tela cheia", { prefs.fullscreen }) { prefs.fullscreen = it }
        rows += toggleRow("Animações", { prefs.animations }) { prefs.animations = it }
        rows += MenuSheet.Row("Botão de confirmar", value = confirmLabel(), closeOnClick = false) { h ->
            prefs.confirmWithB = !prefs.confirmWithB; applyAppearance(); h.setValue(confirmLabel())
        }
        rows += MenuSheet.Row(getString(R.string.reset), danger = true) {
            prefs.resetAppearance(); applyAppearance(); refreshGrid(); customizeMenu(rows.size - 1)
        }
        sheet.show(getString(R.string.customize), rows, focus = focus)
    }

    private fun confirmLabel() = if (prefs.confirmWithB) "B (Nintendo)" else "A (Xbox)"

    private fun <T> choose(title: String, options: List<T>, current: T, label: (T) -> String, index: Int, set: (T) -> Unit) {
        sheet.show(
            title,
            options.map { opt ->
                MenuSheet.Row(label(opt), checked = opt == current) {
                    set(opt); applyAppearance(); customizeMenu(index)
                }
            },
            focus = options.indexOf(current),
            onCancel = { customizeMenu(index) },
        )
    }

    // ================================================================ Papel de parede

    private fun pickWallpaper() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_WALLPAPER)
        } catch (e: Exception) {
            toast(getString(R.string.no_picker))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_WALLPAPER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        releaseWallpaperPermission()
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.wallpaperUri = uri.toString()
        loadWallpaper()
    }

    private fun releaseWallpaperPermission() {
        prefs.wallpaperUri?.let { old ->
            runCatching {
                contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    private fun removeWallpaper() {
        releaseWallpaperPermission()
        prefs.wallpaperUri = null
        showWallpaper(null)
    }

    private fun loadWallpaper() {
        val saved = prefs.wallpaperUri ?: return showWallpaper(null)
        val metrics = resources.displayMetrics
        val maxSide = maxOf(metrics.widthPixels, metrics.heightPixels)
        worker.execute {
            val bmp: Bitmap? = try {
                val source = ImageDecoder.createSource(contentResolver, Uri.parse(saved))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    // Reduz imagens enormes para o tamanho da tela (economiza memória).
                    val largest = maxOf(info.size.width, info.size.height)
                    var sample = 1
                    while (largest / (sample * 2) >= maxSide) sample *= 2
                    decoder.setTargetSampleSize(sample)
                }
            } catch (e: Exception) {
                null
            }
            main.post {
                if (bmp == null) {
                    prefs.wallpaperUri = null
                    toast(getString(R.string.wallpaper_error))
                }
                showWallpaper(bmp)
            }
        }
    }

    private fun showWallpaper(bmp: Bitmap?) {
        wallpaper.setImageBitmap(bmp)
        wallpaper.visibility = if (bmp != null) View.VISIBLE else View.GONE
        dim.visibility = wallpaper.visibility
    }

    // ================================================================ Util

    private fun startSafely(intent: Intent): Boolean = runCatching {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_WALLPAPER = 1001
    }
}
