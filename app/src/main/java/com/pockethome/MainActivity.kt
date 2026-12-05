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

class MainActivity : Activity() {

    internal lateinit var prefs: Prefs
    internal lateinit var adapter: AppAdapter

    internal lateinit var root: View
    internal lateinit var grid: AutoGridView
    internal lateinit var hud: TextView
    internal lateinit var ambient: View
    internal lateinit var waves: WavesView
    internal lateinit var continueRow: View
    internal var continueSpec: ContinueSpec? = null
    internal lateinit var continueItems: LinearLayout
    internal lateinit var wallpaper: ImageView
    internal lateinit var dim: View
    internal lateinit var empty: TextView
    internal lateinit var tabs: LinearLayout
    internal lateinit var tabsScroll: android.widget.HorizontalScrollView
    /** Destaque da aba atual: um "pílula" que desliza até a aba nova. */
    internal lateinit var tabIndicator: View
    internal var selectedTabView: View? = null
    internal var indicatorAnim: android.animation.ValueAnimator? = null
    internal lateinit var hints: LinearLayout
    internal lateinit var sheet: MenuSheet
    internal lateinit var keyTester: KeyTester
    internal var pendingReport: String? = null

    internal val worker = Executors.newSingleThreadExecutor()
    internal val main = Handler(Looper.getMainLooper())

    internal var allApps: List<AppEntry> = emptyList()
    internal var loading = false
    internal var reloadPending = false
    internal var clearIconCachePending = false
    internal val refreshPackages = Runnable { if (lifecycleResumed && dirty) loadApps() }
    internal var dirty = true
    internal var orderDirty = false
    internal var loadedIconPx = 0
    /** Cor e estilo de destaque já aplicados (para só refazer o seletor quando mudarem). */
    internal var appliedStyleKey: String? = null
    internal var wallpaperGeneration = 0L
    internal var wallpaperLoading = false
    internal var wallpaperFailures = 0

    // ================================================================ Ciclo de vida

    private var controllerProbe = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controllerProbe = packageName == "com.pockethome.preview" &&
            intent.getBooleanExtra("pockethome_test_controls", false)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        enableEdgeToEdge()
        sheet = MenuSheet(this, prefs)

        root = findViewById(R.id.root)
        Diag.tActivity = android.os.SystemClock.elapsedRealtime() - Diag.appStart
        keyTester = KeyTester(root as android.widget.FrameLayout) { diagnosticsMenu(focus = 8) }
        grid = findViewById(R.id.grid)
        if (!Diag.startupLogged) grid.onFirstIconsDrawn = {
            Diag.startupLogged = true
            Diag.tIconsShown = android.os.SystemClock.elapsedRealtime() - Diag.appStart
            main.post { Diag.log("Abertura", "primeiro desenho dos ícones em ${Diag.tIconsShown} ms") }
        }
        wallpaper = findViewById(R.id.wallpaper)
        dim = findViewById(R.id.dim)
        empty = findViewById(R.id.empty)
        tabs = findViewById(R.id.tabs)
        tabsScroll = findViewById(R.id.tabs_scroll)
        tabsScroll.isFocusable = false
        // A barra vira [destaque deslizante] + [abas] por cima, numa moldura.
        run {
            val parent = tabs.parent as android.view.ViewGroup
            parent.removeView(tabs)
            val box = android.widget.FrameLayout(this)
            tabIndicator = View(this).apply { visibility = View.INVISIBLE }
            box.addView(tabIndicator, android.widget.FrameLayout.LayoutParams(0, dp(36f).toInt(), Gravity.CENTER_VERTICAL))
            box.addView(tabs, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, dp(40f).toInt()))
            parent.addView(box)
        }
        // A barra de abas pode receber o foco do controle (direcional para cima): ←/→ trocam de aba,
        // A/B/↓ voltam para a grade. Nunca abre um app a partir daqui.
        tabs.isFocusable = true
        tabs.isFocusableInTouchMode = false
        tabs.defaultFocusHighlightEnabled = false
        tabs.setOnFocusChangeListener { _, _ -> moveTabIndicator(selectedTabView) }
        // A largura da barra mudou (girar a tela): refaz as abas para caberem no espaço novo.
        tabsScroll.isHorizontalFadingEdgeEnabled = true
        tabsScroll.setFadingEdgeLength(dp(28f).toInt())
        tabsScroll.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l > 0 && r - l != oldR - oldL) tabs.post { buildTabs() }
        }
        hud = findViewById(R.id.hud)
        ambient = findViewById(R.id.ambient)
        waves = findViewById(R.id.waves)
        continueRow = findViewById(R.id.continue_row)
        continueItems = findViewById(R.id.continue_items)
        hints = findViewById(R.id.hints)
        // Toque: engrenagem abre o menu; tocar e segurar abre direto a personalização.
        findViewById<View>(R.id.settings).apply {
            // Só toque: pelo controle o menu abre com START (e o foco nunca para na engrenagem).
            focusable = View.NOT_FOCUSABLE
            setOnClickListener { launcherMenu() }
            setOnLongClickListener { customizeMenu(); true }
        }

        adapter = AppAdapter(this)
        adapter.placeholders = 24 // formas cinza até a primeira carga
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> launch(pos) }
        grid.setOnItemLongClickListener { _, _, pos, _ -> appMenu(pos); true }
        // Colunas e ícones são decididos na medição da grade, já com a largura nova (ver AutoGridView).
        grid.onSpec = { width, _, portrait -> applyGridSpec(width, portrait) }
        grid.onSwipe = { dir -> swipeTab(dir) }
        // Foco saiu da grade (ex.: subiu para a fileira Continuar): tira o destaque dela,
        // para não parecer que há dois itens selecionados. Voltou: destaca de novo.
        grid.setOnFocusChangeListener { _, has ->
            adapter.highlightActive = has
            setHighlighted(grid.selectedItemPosition, has)
            if (has) applyAmbient()
        }
        grid.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) = highlight(pos)
            override fun onNothingSelected(parent: AdapterView<*>?) = highlight(-1)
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

        registerBack()
        applyAppearance()
        loadWallpaper()
        // Linha do tempo: primeiro quadro desenhado.
        window.decorView.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            var done = false
            override fun onDraw() {
                if (done) return
                done = true
                Diag.tFirstFrame = android.os.SystemClock.elapsedRealtime() - Diag.appStart
                val l = this
                main.post { runCatching { window.decorView.viewTreeObserver.removeOnDrawListener(l) } }
            }
        })
        // Aviso de travamento anterior (o arquivo é verificado fora da thread principal).
        main.postDelayed({
            if (Diag.hasCrash) toast(getString(R.string.crashed_before))
        }, 1500)
    }

    override fun onResume() {
        super.onResume()
        lifecycleResumed = true
        applyFullscreen()
        updateWaves()
        if (prefs.showHud) startHud()
        // Recarrega só se algo mudou (app instalado/removido, ou um app aberto mudou a ordem por uso).
        if (dirty) loadApps()
        else if (orderDirty && prefs.sort != Prefs.Sort.ALPHA) refreshGrid()
        // Em ordem alfabética a lista não muda ao abrir um app, mas a fileira Continuar sim.
        else if (orderDirty) buildContinue()
        orderDirty = false
        // Papel de parede que falhou (ex.: logo após ligar o aparelho): tenta de novo.
        if (prefs.wallpaperUri != null && wallpaper.visibility != View.VISIBLE && !wallpaperLoading && wallpaperFailures in 1..3) loadWallpaper()
    }

    override fun onPause() {
        lifecycleResumed = false
        main.removeCallbacks(refreshPackages)
        waves.running = false // fundo animado para quando o launcher sai da tela
        stopHud()
        if (keyTester.active) keyTester.stop(reopen = false)
        super.onPause()
    }

    override fun onStop() {
        // Guarda o registro para aparecer como "sessão anterior" se o launcher for reiniciado.
        worker.execute { Diag.saveLog(this) }
        super.onStop()
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean {
        if (keyTester.active && keyTester.onMotion(ev)) return true
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullscreen()
    }

    // ================================================================ Diagnóstico

    internal val hudTick = object : Runnable {
        override fun run() {
            val (frames, jank, worst) = Diag.takeFrameWindow()
            hud.text = buildString {
                append("FPS ").append(frames)
                append(" · travados ").append(jank)
                append(" · pior ").append("%.1f".format(worst)).append(" ms\n")
                append(Diag.memoryLine()).append('\n')
                append("ícones: ").append(Diag.cacheLine()).append('\n')
                append("carga: ").append(Diag.lastLoadApps).append(" apps em ").append(Diag.lastLoadMs).append(" ms\n")
                append(Diag.gridInfo).append('\n')
                append("travados gastam em: ").append(Diag.jankBreakdown())
            }
            main.postDelayed(this, 1000)
        }
    }

    internal fun startHud() {
        hud.visibility = View.VISIBLE
        Diag.startFrameMetrics(this)
        sheet.observeFrames(true)
        main.removeCallbacks(hudTick)
        main.post(hudTick)
    }

    internal fun stopHud() {
        main.removeCallbacks(hudTick)
        Diag.stopFrameMetrics()
        sheet.observeFrames(false)
    }

    internal fun <T> onWorker(work: () -> T, done: (T) -> Unit) {
        val deliver = sheet.guardAsyncResult(done)
        worker.execute { val r = work(); main.post { deliver(r) } }
    }

    override fun onDestroy() {
        main.removeCallbacks(refreshPackages)
        runCatching { unregisterReceiver(packageReceiver) }
        sheet.dismiss()
        worker.shutdownNow()
        super.onDestroy()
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

    /**
     * Voltar na tela inicial: o launcher nunca fecha. Com o foco na barra de abas, volta para
     * os apps. Android 13+: pelo OnBackInvokedCallback (o único chamado pelo gesto de voltar
     * a partir do Android 16); antes disso, pelo onBackPressed.
     */
    private fun onLauncherBack() {
        if (tabs.hasFocus()) focusContent()
    }

    private fun registerBack() {
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT) { onLauncherBack() }
    }

    @android.annotation.SuppressLint("GestureBackNavigation") // só Android 10–12; 13+ usa registerBack()
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { onLauncherBack() }

    /** Girou a tela: refaz o cabeçalho e as colunas. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Diag.log("Tela", "girou: ${newConfig.screenWidthDp}×${newConfig.screenHeightDp} dp")
        sheet.relayout()
        // Antes refazia toda a aparência (fundo, abas, recursos). Agora só o que depende da tela.
        updateHintsVisibility()
        grid.recomputeSpec()
        logNextFrame("girou → tela desenhada")
    }

    /** Registra quanto tempo até o próximo quadro ser desenhado. */
    internal fun logNextFrame(what: String) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val vto = window.decorView.viewTreeObserver
        val listener = object : android.view.ViewTreeObserver.OnDrawListener {
            var done = false
            override fun onDraw() {
                if (done) return
                done = true
                val l = this
                main.post { runCatching { window.decorView.viewTreeObserver.removeOnDrawListener(l) } }
                Diag.log("Tela", "$what em ${android.os.SystemClock.elapsedRealtime() - t0} ms")
            }
        }
        vto.addOnDrawListener(listener)
    }

    internal val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkg = intent.data?.schemeSpecificPart
            AppRepository.invalidate(pkg)
            // Desinstalado de vez (não é atualização): apaga fixado, oculto, nome, categoria e uso.
            if (pkg != null && intent.action == Intent.ACTION_PACKAGE_REMOVED &&
                !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                prefs.forgetPackage(pkg)
                Diag.log("Apps", "desinstalado: $pkg (dados apagados)")
            }
            dirty = true
            // Com o launcher na tela (mesmo com um menu aberto, que tira o foco da janela).
            if (lifecycleResumed) {
                main.removeCallbacks(refreshPackages)
                main.postDelayed(refreshPackages, 250L)
            }
        }
    }

    // ================================================================ Estado das abas e do fundo

    internal var tabCounts: Map<String, Int> = emptyMap()

    internal var lifecycleResumed = false

    internal var ambientColor = Color.TRANSPARENT
    internal var ambientAnim: android.animation.ValueAnimator? = null
    internal var wallpaperColor: Int? = null
    internal val ambientDrawable = GlowDrawable()
    internal val backgroundDrawable = SmoothBackgroundDrawable(Color.BLACK, Color.BLACK)

    // ================================================================ Controles

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // A árvore de acessibilidade do GridView não expõe o índice selecionado de forma estável.
        // A prévia só expõe esse estado quando o roteiro de teste habilita a sonda.
        if (controllerProbe && event.keyCode in KeyEvent.KEYCODE_F11..KeyEvent.KEYCODE_F12) {
            onPress(event) {
                if (event.keyCode == KeyEvent.KEYCODE_F11 && adapter.itemOrNull(0) != null) {
                    grid.requestFocusFromTouch()
                    select(0)
                } else if (event.keyCode == KeyEvent.KEYCODE_F12) {
                    val pos = grid.selectedItemPosition
                    val ready = grid.hasFocus() && adapter.itemOrNull(pos) != null
                    android.util.Log.d("PocketHomeTest", "CONTROLES=${currentTab()}|$pos|$ready")
                }
            }
            return true
        }
        if (keyTester.active) return keyTester.onKey(event)
        // Gatilhos não navegam na tela inicial (nem no pressionar, nem no soltar).
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_L2 || event.keyCode == KeyEvent.KEYCODE_BUTTON_R2) return true
        // O foco do controle fica só na grade e na fileira Continuar. Se algo mais pegou o foco
        // (ex.: a barra de abas), devolve para a grade em vez de agir sobre o app selecionado.
        if (currentFocus === tabs && handleTabsKey(event)) return true
        val stray = currentFocus
        if (stray != null && stray !== grid && stray !== tabs && stray.tag !is AppEntry) {
            // Esse aperto só traz o foco de volta; não abre nada.
            if (event.action == KeyEvent.ACTION_DOWN) grid.requestFocus()
            return true
        }
        // ↑ na primeira fileira: vai direto para a barra de abas (ou para a fileira Continuar),
        // sem a busca de foco do Android, que podia passar pelo item errado no caminho.
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && currentFocus === grid &&
            grid.selectedItemPosition in 0 until grid.numColumns.coerceAtLeast(1)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (continueRow.visibility == View.VISIBLE && continueItems.childCount > 0) {
                    val col = grid.selectedItemPosition.coerceAtMost(continueItems.childCount - 1)
                    continueItems.getChildAt(col).requestFocus()
                } else tabs.requestFocus()
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP && currentFocus?.tag is AppEntry) {
            if (event.action == KeyEvent.ACTION_DOWN) tabs.requestFocus()
            return true
        }
        val confirm = KeyEvent.KEYCODE_BUTTON_A
        val cancel = KeyEvent.KEYCODE_BUTTON_B
        val handled = when (event.keyCode) {
            confirm -> { onPress(event) {
                val focus = currentFocus
                when {
                    focus?.tag is AppEntry -> launchApp(focus.tag as AppEntry, focus)
                    focus !== grid -> grid.requestFocus()
                    // Depois de usar o toque nada fica selecionado: o 1º aperto só seleciona.
                    grid.selectedItemPosition < 0 -> { grid.requestFocusFromTouch(); select(0) }
                    else -> launch(grid.selectedItemPosition)
                }
            }; true }
            cancel -> true // já estamos no início
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y -> { onPress(event) {
                val focus = currentFocus
                when {
                    focus?.tag is AppEntry -> appMenuFor(focus.tag as AppEntry, focus)
                    focus === grid -> appMenu(grid.selectedItemPosition)
                }
            }; true }
            KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_MENU -> { onPress(event) { launcherMenu(fromController = true) }; true }
            KeyEvent.KEYCODE_BUTTON_SELECT -> { onPress(event) { customizeMenu() }; true }
            KeyEvent.KEYCODE_BUTTON_L1 -> { onPress(event) { switchTab(-1) }; true }
            KeyEvent.KEYCODE_BUTTON_R1 -> { onPress(event) { switchTab(+1) }; true }
            else -> false
        }
        return handled || super.dispatchKeyEvent(event)
    }

    internal inline fun onPress(event: KeyEvent, repeat: Boolean = false, action: () -> Unit) {
        if (event.action == KeyEvent.ACTION_DOWN && (repeat || event.repeatCount == 0)) action()
    }

    // Apps e grade: AppsGrid.kt · Abas: Tabs.kt · Aparência: Appearance.kt
    // Papel de parede: Wallpaper.kt · Menus: Menus.kt e DiagnosticsMenu.kt

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SAVE_REPORT) {
            val text = pendingReport; pendingReport = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && text != null) worker.execute {
                val ok = runCatching { contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null }
                    .getOrDefault(false)
                main.post { toast(if (ok) "Relatório salvo" else "Não foi possível salvar") }
            }
            return
        }
        if (requestCode != REQ_WALLPAPER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        releaseWallpaperPermission()
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.wallpaperUri = uri.toString()
        loadWallpaper(userPicked = true)
    }

    // ================================================================ Util

    internal fun startSafely(intent: Intent): Boolean = runCatching {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)

    internal fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    internal fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        internal const val REQ_WALLPAPER = 1001
        internal const val REQ_SAVE_REPORT = 1002

        /** Cores do XMB por mês (jan → dez), aproximadas. */
        internal val MONTH_COLORS = intArrayOf(
            0xFFB0BEC5.toInt(), 0xFFFFD54F.toInt(), 0xFF9CCC65.toInt(), 0xFFF48FB1.toInt(),
            0xFF4CAF50.toInt(), 0xFFAB47BC.toInt(), 0xFF26C6DA.toInt(), 0xFF42A5F5.toInt(),
            0xFF7E57C2.toInt(), 0xFFFFA726.toInt(), 0xFF8D6E63.toInt(), 0xFFE53935.toInt(),
        )
    }
}
