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
    internal lateinit var continueItems: LinearLayout
    internal lateinit var wallpaper: ImageView
    internal lateinit var dim: View
    internal lateinit var empty: TextView
    internal lateinit var tabs: LinearLayout
    internal lateinit var tabsScroll: android.widget.HorizontalScrollView
    /** Destaque da aba atual: um "pílula" que desliza até a aba nova. */
    internal lateinit var tabIndicator: View
    private var indicatorAnim: android.animation.ValueAnimator? = null
    internal lateinit var hints: LinearLayout
    internal lateinit var sheet: MenuSheet
    internal lateinit var keyTester: KeyTester
    internal var pendingReport: String? = null

    internal val worker = Executors.newSingleThreadExecutor()
    internal val main = Handler(Looper.getMainLooper())

    internal var allApps: List<AppEntry> = emptyList()
    internal var loading = false
    internal var reloadPending = false
    internal var dirty = true
    internal var orderDirty = false
    internal var loadedIconPx = 0
    internal var wallpaperLoading = false
    internal var wallpaperFailures = 0

    // ================================================================ Ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        enableEdgeToEdge()
        sheet = MenuSheet(this, prefs)

        root = findViewById(R.id.root)
        Diag.tActivity = android.os.SystemClock.elapsedRealtime() - Diag.appStart
        keyTester = KeyTester(root as android.widget.FrameLayout) { diagnosticsMenu(focus = 8) }
        grid = findViewById(R.id.grid)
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
        tabs.setOnFocusChangeListener { _, _ -> buildTabs() }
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
            setOnClickListener { launcherMenu() }
            setOnLongClickListener { customizeMenu(); true }
        }

        adapter = AppAdapter(this)
        adapter.placeholders = 24 // formas cinza até a primeira carga
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ -> launch(pos) }
        grid.setOnItemLongClickListener { _, _, pos, _ -> appMenu(pos); true }
        // Colunas e ícones são decididos na medição da grade, já com a largura nova (ver AutoGridView).
        grid.onSpec = { width, height, portrait -> applyGridSpec(width, height, portrait) }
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
            if (Diag.hasCrash) toast("O launcher fechou inesperadamente antes. Veja em Menu → Diagnóstico")
        }, 1500)
        // Primeira abertura: guia de controles.
        if (!prefs.guideSeen) main.postDelayed({ if (!isFinishing) showGuide(firstRun = true) }, 700)
    }

    override fun onResume() {
        super.onResume()
        lifecycleResumed = true
        applyFullscreen()
        updateWaves()
        if (prefs.showHud) startHud()
        // Recarrega só se algo mudou (app instalado/removido, ou um app aberto mudou a ordem por uso).
        if (dirty || (orderDirty && prefs.sort != Prefs.Sort.ALPHA)) loadApps()
        // Em ordem alfabética a lista não muda ao abrir um app, mas a fileira Continuar sim.
        else if (orderDirty) buildContinue()
        orderDirty = false
        // Papel de parede que falhou (ex.: logo após ligar o aparelho): tenta de novo.
        if (prefs.wallpaperUri != null && wallpaper.visibility != View.VISIBLE && !wallpaperLoading && wallpaperFailures in 1..3) loadWallpaper()
    }

    override fun onPause() {
        lifecycleResumed = false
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

    /**
     * Desenha o launcher também atrás das barras do sistema (no Android 15+ já é assim).
     * Sem isso, no Android 13 do RP6 as barras ficavam com outra cor. O conteúdo continua
     * fora das barras pelo recuo (fitsSystemWindows) do layout.
     */
    internal fun enableEdgeToEdge() {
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

    internal fun applyFullscreen() {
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
        main.removeCallbacks(hudTick)
        main.post(hudTick)
    }

    internal fun stopHud() {
        main.removeCallbacks(hudTick)
        Diag.stopFrameMetrics(this)
    }

    internal fun <T> onWorker(work: () -> T, done: (T) -> Unit) {
        worker.execute { val r = work(); main.post { done(r) } }
    }

    override fun onDestroy() {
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
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { onLauncherBack() }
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

    internal fun updateHintsVisibility() {
        val wide = resources.configuration.screenWidthDp >= 600
        if (hints.childCount == 0) buildHints(hints)
        hints.visibility = if (prefs.showHints && wide) View.VISIBLE else View.GONE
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
            if (hasWindowFocus()) loadApps()
        }
    }

    // ================================================================ Aparência

    internal fun applyAppearance() {
        val accent = prefs.accent.color
        val bg = prefs.background
        // Um só fundo, na janela (menos sobreposição de pintura que fundo na janela + na tela).
        root.background = null
        backgroundDrawable.setColors(bg.top, bg.bottom)
        if (window.decorView.background !== backgroundDrawable) window.setBackgroundDrawable(backgroundDrawable)

        dim.setBackgroundColor(Color.argb(prefs.dim.alpha, 0, 0, 0))

        adapter.showLabels = prefs.showLabels
        adapter.textSizeSp = prefs.textSize.sp
        adapter.refreshTextParams()
        adapter.accent = accent
        adapter.animations = prefs.animations
        adapter.shadow = wallpaper.visibility == View.VISIBLE
        grid.verticalSpacing = dp(prefs.spacing.dp.toFloat()).toInt()
        grid.setSelector(selectorDrawable(accent))
        layoutGrid()

        // Dicas dos botões só em tela larga (ex.: RP6 deitado). Em pé não cabem e o uso é por toque.
        val wide = resources.configuration.screenWidthDp >= 600
        hints.removeAllViews()
        buildHints(hints)
        hints.visibility = if (prefs.showHints && wide) View.VISIBLE else View.GONE
        buildTabs()
        buildContinue() // o cartão de seleção da fileira usa a cor de destaque

        adapter.notifyDataSetChanged()
        applyAmbient()
        updateWaves()
        // Tamanho do ícone mudou: os bitmaps são refeitos no tamanho novo.
        if (loadedIconPx != 0 && loadedIconPx != iconPx()) loadApps()
    }

    internal fun iconPx() = dp(prefs.iconSize.dp.toFloat()).toInt()


    /**
     * Grade: número de colunas escolhido (em pé / deitado) ou automático pelo tamanho do ícone.
     * As colunas dividem a largura toda, sem sobras nas laterais.
     */
    internal fun layoutGrid() = grid.recomputeSpec()

    /** Chamado pela AutoGridView durante a medição, com a largura útil e a orientação reais. */
    internal fun applyGridSpec(width: Int, height: Int, portrait: Boolean) {
        val chosen = if (portrait) prefs.columnsPortrait else prefs.columnsLandscape
        val iconPx = iconPx()
        val minCell = iconPx + dp(20f).toInt()
        val cols = if (chosen > 0) chosen else (width / minCell).coerceIn(3, 12)
        val cell = width / cols
        // Se o usuário pedir muitas colunas, o ícone encolhe para caber na célula.
        var px = minOf(iconPx, cell - dp(12f).toInt())
        // Deitado (pouca altura): reduz os ícones na mesma proporção para caber ~3 fileiras
        // no tamanho Médio. É uma escala, não um teto: Pequeno/Grande/Enorme continuam diferentes.
        if (!portrait && height > 0) {
            // Usa a altura como se a fileira Continuar não existisse: assim o ícone tem o mesmo
            // tamanho em todas as abas (antes mudava ao entrar/sair da aba Todos).
            val height = height + if (continueRow.visibility == View.VISIBLE)
                (continueRow.height.takeIf { it > 0 } ?: dp(60f).toInt()) else 0
            // Altura de uma célula ≈ ícone × k (sombra + aumento na seleção) + recuos + nome.
            val k = if (prefs.iconShadow) 1.32f else 1.12f
            val textPx = if (prefs.showLabels) dp(prefs.textSize.sp * 1.35f + 5f).toInt() else 0
            // ~2,75 fileiras visíveis (3 cheias deixavam o ícone pequeno demais com nomes).
            // O espaço entre linhas NÃO entra aqui: ele deve aumentar a distância entre as
            // fileiras, não encolher os ícones (antes encolhia e o espaço parecia não mudar).
            val fit = (((height / 2.75f).toInt() - dp(18f).toInt() - textPx) / k).toInt()
            val mediumPx = dp(Prefs.IconSize.MEDIUM.dp.toFloat())
            if (fit > 0 && fit < mediumPx) px = minOf(px, (iconPx * fit / mediumPx).toInt())
        }
        px = px.coerceAtLeast(dp(28f).toInt())
        Diag.layoutPasses++
        Diag.skippedPasses = grid.skippedPasses
        Diag.gridInfo = "${if (portrait) "em pé" else "deitado"}, largura ${width}px, $cols colunas × ${cell}px, ícone ${px}px"
        Diag.log("Grade", Diag.gridInfo)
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
    internal fun selectorDrawable(accent: Int): StateListDrawable {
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
        return StateListDrawable().apply {
            setEnterFadeDuration(110)
            setExitFadeDuration(110)
            addState(intArrayOf(android.R.attr.state_pressed), card(0x55, 0x30))
            addState(intArrayOf(android.R.attr.state_focused), card(0x30, 0x1C))
            addState(intArrayOf(android.R.attr.state_selected), card(0x30, 0x1C))
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    /** Dicas em "chips" pequenos no rodapé: botão colorido + ação. Também funcionam pelo toque. */
    internal fun buildHints(hints: LinearLayout) {
        val confirm = if (prefs.confirmWithB) "B" else "A"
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

    // ================================================================ Abas

    internal var tabCounts: Map<String, Int> = emptyMap()

    internal fun tabLabel(id: String) = when (id) {
        Prefs.TAB_ALL -> "Todos"
        Prefs.TAB_FAV -> "Favoritos"
        else -> Category.entries.firstOrNull { it.name == id }?.label ?: id
    }

    /** Todos, Favoritos (se houver fixados) e as categorias que têm apps e não foram escondidas. */
    internal fun availableTabs(): List<String> = buildList {
        val hiddenTabs = prefs.hiddenTabs
        add(Prefs.TAB_ALL)
        if ((tabCounts[Prefs.TAB_FAV] ?: 0) > 0 && Prefs.TAB_FAV !in hiddenTabs) add(Prefs.TAB_FAV)
        for (c in Category.entries) {
            if ((tabCounts[c.name] ?: 0) > 0 && c.name !in hiddenTabs) add(c.name)
        }
    }

    internal fun currentTab(): String = prefs.tabId.takeIf { it in availableTabs() } ?: Prefs.TAB_ALL

    /** L1/R1 (ou tocar na aba): troca de aba, em ciclo. */
    internal fun switchTab(direction: Int, keepTabsFocus: Boolean = false) {
        val list = availableTabs()
        val i = list.indexOf(currentTab())
        selectTab(list[(i + direction + list.size) % list.size], direction, keepTabsFocus)
    }

    /** Deslizou o dedo: troca de aba; na primeira/última aba a grade só volta ao lugar. */
    internal fun swipeTab(direction: Int) {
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

    internal fun selectTab(tab: String, direction: Int = 0, keepTabsFocus: Boolean = false) {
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

    internal fun buildTabs() {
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
        tabs.post {
            moveTabIndicator(target)
            target?.let { v -> tabsScroll.smoothScrollTo((v.left - dp(48f).toInt()).coerceAtLeast(0), 0) }
        }
    }

    /**
     * Faz todas as abas caberem na barra: primeiro diminui o espaço em volta do texto
     * (de 14 até 6 dp) e, se ainda faltar, reduz um pouco a letra (até 12,5 sp). Antes a última
     * aba ficava cortada na borda. Se nem assim couber, a barra rola e a borda esmaece.
     */
    private fun fitTabs(views: List<TextView>) {
        val avail = tabsScroll.width - tabsScroll.paddingLeft - tabsScroll.paddingRight
        if (avail <= 0 || views.isEmpty()) return
        val n = views.size
        val margins = n * dp(4f)
        val minPad = dp(6f); val maxPad = dp(14f)
        val text = views.sumOf { android.text.Layout.getDesiredWidth(it.text, it.paint).toDouble() }.toFloat()
        var pad = (avail - text - margins) / (2 * n)
        if (pad < minPad) {
            val scale = ((avail - margins - 2 * n * minPad) / text).coerceIn(12.5f / 15f, 1f)
            views.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * scale) }
            pad = minPad
        }
        val p = pad.coerceIn(minPad, maxPad).toInt()
        views.forEach { it.setPadding(p, 0, p, 0) }
    }

    /** Desliza (ou coloca direto, sem animações) o destaque até a aba [v]. */
    private fun moveTabIndicator(v: View?) {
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

    internal fun buttonColor(button: String) = when (button) {
        "A" -> 0xFF43A047.toInt()
        "B" -> 0xFFE53935.toInt()
        "X" -> 0xFF1E88E5.toInt()
        "Y" -> 0xFFFDD835.toInt()
        else -> 0x66FFFFFF
    }

    /** Aumenta levemente o app selecionado e devolve o anterior ao tamanho normal. */
    internal fun highlight(pos: Int) {
        val old = adapter.selected
        adapter.selected = pos
        setHighlighted(old, false)
        if (adapter.highlightActive) {
            setHighlighted(pos, true)
            adapter.itemOrNull(pos)?.let { if (prefs.ambient == Prefs.Ambient.APP) setAmbient(it.color) }
        }
    }

    /** Liga/desliga o destaque (nome branco + ícone maior) de uma célula visível. */
    internal fun setHighlighted(pos: Int, on: Boolean) {
        val cell = grid.getChildAt(pos - grid.firstVisiblePosition) ?: return
        cell.findViewById<TextView>(R.id.label)?.setTextColor(if (on) Color.WHITE else 0xD9FFFFFF.toInt())
        val box = cell.findViewById<View>(R.id.icon)?.parent as? View ?: return
        val scale = if (on && prefs.animations) AppAdapter.SELECTED_SCALE else 1f
        if (prefs.animations) box.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
        else { box.scaleX = scale; box.scaleY = scale }
    }

    // ================================================================ Fundo animado

    /**
     * Ondas estilo XMB: visíveis se a opção estiver ligada; animando só com o launcher na tela,
     * animações ligadas, sem economia de bateria e com as animações do sistema ativas.
     */
    internal fun updateWaves() {
        val on = prefs.waves
        waves.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) { waves.running = false; return }
        val base = when (prefs.waveColor) {
            Prefs.WaveColor.ACCENT -> prefs.accent.color
            Prefs.WaveColor.WHITE -> Color.WHITE
            // Como o XMB do PS3: uma cor para cada mês do ano.
            Prefs.WaveColor.MONTH -> MONTH_COLORS[java.util.Calendar.getInstance().get(java.util.Calendar.MONTH)]
        }
        waves.color = Color.rgb(
            (Color.red(base) + 255) / 2, (Color.green(base) + 255) / 2, (Color.blue(base) + 255) / 2,
        )
        val power = getSystemService(android.os.PowerManager::class.java)
        val systemAnim = runCatching {
            android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE)
        }.getOrDefault(1f)
        waves.fps = if (prefs.waves60) 60 else 30
        waves.running = prefs.animations && !power.isPowerSaveMode && systemAnim > 0f && hasWindowFocusOrResumed()
    }

    private fun hasWindowFocusOrResumed() = !isFinishing && lifecycleResumed
    private var lifecycleResumed = false

    // ================================================================ Fundo dinâmico

    internal var ambientColor = Color.TRANSPARENT
    internal var ambientAnim: android.animation.ValueAnimator? = null
    internal var wallpaperColor: Int? = null
    internal val ambientDrawable = GlowDrawable()
    internal val backgroundDrawable = SmoothBackgroundDrawable(Color.BLACK, Color.BLACK)

    /** Aplica o modo do fundo dinâmico (desligado, cor do app ou do papel de parede). */
    internal fun applyAmbient() {
        when (prefs.ambient) {
            Prefs.Ambient.OFF -> { ambient.visibility = View.GONE; return }
            Prefs.Ambient.WALLPAPER -> setAmbient(wallpaperColor ?: prefs.accent.color)
            Prefs.Ambient.APP -> setAmbient(adapter.itemOrNull(grid.selectedItemPosition)?.color ?: prefs.accent.color)
        }
        ambient.visibility = View.VISIBLE
    }

    /** Troca a cor do brilho com uma transição curta. */
    internal fun setAmbient(target: Int) {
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

    // ================================================================ Continuar

    /** Fileira com os últimos apps abertos, só na aba Todos. Navegável pelo controle (direcional para cima). */
    internal fun buildContinue() {
        val recents = if (prefs.showContinue && currentTab() == Prefs.TAB_ALL) AppRepository.recent(allApps, prefs, 8) else emptyList()
        val wasVisible = continueRow.visibility == View.VISIBLE
        continueItems.removeAllViews()
        continueRow.visibility = if (recents.isEmpty()) View.GONE else View.VISIBLE
        val size = dp(44f).toInt()
        val accent = prefs.accent.color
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
                setOnFocusChangeListener { _, has -> if (has && prefs.ambient == Prefs.Ambient.APP) setAmbient(app.color) }
                clipToPadding = false
                val ratio = if (loadedIconPx > 0) app.icon.width.toFloat() / loadedIconPx else 1f
                val view = (size * ratio).toInt()
                val m = -(view - size) / 2
                addView(ImageView(this@MainActivity).apply { setImageBitmap(app.icon) },
                    android.widget.FrameLayout.LayoutParams(view, view).apply { setMargins(m, m, m, m) })
            }
            continueItems.addView(cell)
        }
        if (wasVisible != (continueRow.visibility == View.VISIBLE)) Diag.log("Continuar", if (recents.isEmpty()) "oculta" else "${recents.size} apps")
    }

    // ================================================================ Controles

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (keyTester.active) return keyTester.onKey(event)
        // O foco do controle fica só na grade e na fileira Continuar. Se algo mais pegou o foco
        // (ex.: a barra de abas), devolve para a grade em vez de agir sobre o app selecionado.
        if (currentFocus === tabs && handleTabsKey(event)) return true
        val stray = currentFocus
        if (stray != null && stray !== grid && stray !== tabs && stray.tag !is AppEntry) {
            // Esse aperto só traz o foco de volta; não abre nada.
            if (event.action == KeyEvent.ACTION_DOWN) grid.requestFocus()
            return true
        }
        val confirm = if (prefs.confirmWithB) KeyEvent.KEYCODE_BUTTON_B else KeyEvent.KEYCODE_BUTTON_A
        val cancel = if (prefs.confirmWithB) KeyEvent.KEYCODE_BUTTON_A else KeyEvent.KEYCODE_BUTTON_B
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
            KeyEvent.KEYCODE_MENU -> { onPress(event) { launcherMenu() }; true }
            KeyEvent.KEYCODE_BUTTON_SELECT -> { onPress(event) { customizeMenu() }; true }
            KeyEvent.KEYCODE_BUTTON_L1 -> { onPress(event) { switchTab(-1) }; true }
            KeyEvent.KEYCODE_BUTTON_R1 -> { onPress(event) { switchTab(+1) }; true }
            KeyEvent.KEYCODE_BUTTON_L2 -> { onPress(event, repeat = true) { pageJump(-1) }; true }
            KeyEvent.KEYCODE_BUTTON_R2 -> { onPress(event, repeat = true) { pageJump(+1) }; true }
            else -> false
        }
        return handled || super.dispatchKeyEvent(event)
    }

    /** Teclas com o foco na barra de abas. */
    private fun handleTabsKey(e: KeyEvent): Boolean {
        val confirm = if (prefs.confirmWithB) KeyEvent.KEYCODE_BUTTON_B else KeyEvent.KEYCODE_BUTTON_A
        val cancel = if (prefs.confirmWithB) KeyEvent.KEYCODE_BUTTON_A else KeyEvent.KEYCODE_BUTTON_B
        return when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { onPress(e, repeat = true) { switchTab(-1, keepTabsFocus = true) }; true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { onPress(e, repeat = true) { switchTab(+1, keepTabsFocus = true) }; true }
            confirm, cancel, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                onPress(e) { focusContent() }; true
            }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y -> true // sem app selecionado aqui
            else -> false // ↓, L1/R1, START, SELECT seguem normais
        }
    }

    /** Leva o foco para o conteúdo: fileira Continuar (se houver) ou grade. */
    internal fun focusContent() {
        if (continueRow.visibility == View.VISIBLE && continueItems.childCount > 0) continueItems.getChildAt(0).requestFocus()
        else grid.requestFocus()
    }

    private inline fun onPress(event: KeyEvent, repeat: Boolean = false, action: () -> Unit) {
        if (event.action == KeyEvent.ACTION_DOWN && (repeat || event.repeatCount == 0)) action()
    }

    internal fun select(pos: Int, takeFocus: Boolean = true) {
        if (adapter.count == 0) return
        grid.setSelection(pos.coerceIn(0, adapter.count - 1))
        if (takeFocus) grid.requestFocus()
    }

    /** L2/R2: pula uma tela inteira de ícones. */
    internal fun pageJump(direction: Int) {
        val cols = grid.numColumns.coerceAtLeast(1)
        val rows = (grid.childCount / cols).coerceAtLeast(1)
        select(grid.selectedItemPosition.coerceAtLeast(0) + direction * cols * rows)
    }

    // ================================================================ Apps

    internal fun loadApps() {
        if (loading) { reloadPending = true; return }
        loading = true
        dirty = false
        val px = iconPx()
        worker.execute {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val apps = runCatching { AppRepository.queryAll(this, prefs, px) }
                .onFailure { Diag.error("Apps", "falha ao listar apps", it) }
                .getOrDefault(allApps)
            Diag.lastLoadMs = android.os.SystemClock.elapsedRealtime() - t0
            Diag.lastLoadApps = apps.size
            Diag.log("Apps", "${apps.size} apps carregados em ${Diag.lastLoadMs} ms (${Diag.cacheLine()})")
            adapter.warmLabels(apps.map { it.label })
            main.post {
                loading = false
                adapter.placeholders = 0
                loadedIconPx = px
                adapter.renderPx = px
                if (Diag.tAppsLoaded == 0L) Diag.tAppsLoaded = android.os.SystemClock.elapsedRealtime() - Diag.appStart
                allApps = apps
                refreshGrid()
                if (reloadPending) { reloadPending = false; loadApps() }
            }
        }
    }

    internal fun refreshGrid(
        keep: ComponentName? = adapter.itemOrNull(grid.selectedItemPosition)?.component,
        takeFocus: Boolean = !tabs.hasFocus(),
    ) {
        tabCounts = AppRepository.counts(allApps, prefs.hidden)
        val tab = currentTab()
        val visible = AppRepository.visible(allApps, prefs, tab)
        adapter.submit(visible)
        empty.setText(R.string.loading_empty)
        empty.visibility = if (visible.isEmpty() && allApps.isNotEmpty()) View.VISIBLE else View.GONE
        buildTabs()
        buildContinue()
        applyAmbient()
        if (!Diag.startupLogged && visible.isNotEmpty()) {
            Diag.startupLogged = true
            val sinceStart = android.os.SystemClock.elapsedRealtime() - Diag.appStart
            Diag.tIconsShown = sinceStart
            grid.post { Diag.log("Abertura", "ícones na tela ${sinceStart} ms após iniciar o app") }
        }
        if (visible.isNotEmpty()) select(adapter.indexOf(keep).takeIf { it >= 0 } ?: 0, takeFocus)
    }

    internal fun launch(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        launchApp(app, grid.getChildAt(pos - grid.firstVisiblePosition))
    }

    /** Abre o app; com animações ligadas, a tela cresce a partir do ícone. */
    internal fun launchApp(app: AppEntry, source: View?) {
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

    internal fun appMenu(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        appMenuFor(app, grid.getChildAt(pos - grid.firstVisiblePosition))
    }

    internal fun openAppInfo(component: ComponentName) = startSafely(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", component.packageName, null))
    )

    internal fun uninstall(component: ComponentName) = startSafely(
        Intent(Intent.ACTION_DELETE, Uri.fromParts("package", component.packageName, null))
    )

    // ================================================================ Menus

    // ================================================================ Papel de parede

    internal fun pickWallpaper() {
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

    internal fun releaseWallpaperPermission() {
        prefs.wallpaperUri?.let { old ->
            runCatching {
                contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    internal fun removeWallpaper() {
        releaseWallpaperPermission()
        prefs.wallpaperUri = null
        wallpaperColor = null
        showWallpaper(null)
        applyAmbient()
    }

    internal fun loadWallpaper(userPicked: Boolean = false) {
        val saved = prefs.wallpaperUri ?: return showWallpaper(null)
        wallpaperLoading = true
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
                Diag.error("Papel de parede", "não carregou", e)
                null
            }
            // Cor principal do papel de parede (para o fundo dinâmico), numa cópia bem pequena.
            val color = if (bmp == null) null else runCatching {
                val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, Uri.parse(saved))) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val largest = maxOf(info.size.width, info.size.height)
                    var sample = 1
                    while (largest / (sample * 2) >= 64) sample *= 2
                    d.setTargetSampleSize(sample)
                }
                IconRenderer.dominantColor(small).also { small.recycle() }
            }.getOrNull()
            main.post {
                wallpaperLoading = false
                if (bmp == null) wallpaperFailures++ else wallpaperFailures = 0
                if (bmp == null && userPicked) {
                    // Só esquece a imagem se ela acabou de ser escolhida e não abriu.
                    // Falhas depois (arquivo temporariamente indisponível) tentam de novo.
                    releaseWallpaperPermission()
                    prefs.wallpaperUri = null
                    toast(getString(R.string.wallpaper_error))
                }
                wallpaperColor = color
                showWallpaper(bmp)
                applyAmbient()
            }
        }
    }

    internal fun showWallpaper(bmp: Bitmap?) {
        wallpaper.setImageBitmap(bmp)
        wallpaper.visibility = if (bmp != null) View.VISIBLE else View.GONE
        dim.visibility = wallpaper.visibility
        adapter.shadow = bmp != null
        adapter.notifyDataSetChanged()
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
        private val MONTH_COLORS = intArrayOf(
            0xFFB0BEC5.toInt(), 0xFFFFD54F.toInt(), 0xFF9CCC65.toInt(), 0xFFF48FB1.toInt(),
            0xFF4CAF50.toInt(), 0xFFAB47BC.toInt(), 0xFF26C6DA.toInt(), 0xFF42A5F5.toInt(),
            0xFF7E57C2.toInt(), 0xFFFFA726.toInt(), 0xFF8D6E63.toInt(), 0xFFE53935.toInt(),
        )
    }
}
