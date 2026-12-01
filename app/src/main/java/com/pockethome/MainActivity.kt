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

    private lateinit var prefs: Prefs
    private lateinit var adapter: AppAdapter

    private lateinit var root: View
    private lateinit var grid: AutoGridView
    private lateinit var hud: TextView
    private lateinit var ambient: View
    private lateinit var continueRow: View
    private lateinit var continueItems: LinearLayout
    private lateinit var wallpaper: ImageView
    private lateinit var dim: View
    private lateinit var empty: TextView
    private lateinit var tabs: LinearLayout
    private lateinit var tabsScroll: android.widget.HorizontalScrollView
    private lateinit var hints: LinearLayout
    private lateinit var sheet: MenuSheet
    private lateinit var keyTester: KeyTester
    private var pendingReport: String? = null

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var allApps: List<AppEntry> = emptyList()
    private var loading = false
    private var reloadPending = false
    private var dirty = true
    private var orderDirty = false
    private var loadedIconPx = 0
    private var wallpaperLoading = false
    private var wallpaperFailures = 0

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
        hud = findViewById(R.id.hud)
        ambient = findViewById(R.id.ambient)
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
    }

    override fun onResume() {
        super.onResume()
        applyFullscreen()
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
    private fun enableEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false
    }

    private fun applyFullscreen() {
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

    private val hudTick = object : Runnable {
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

    private fun startHud() {
        hud.visibility = View.VISIBLE
        Diag.startFrameMetrics(this)
        main.removeCallbacks(hudTick)
        main.post(hudTick)
    }

    private fun stopHud() {
        main.removeCallbacks(hudTick)
        Diag.stopFrameMetrics(this)
    }

    private fun diagnosticsMenu(focus: Int = 1) {
        val rows = mutableListOf<MenuSheet.Row>()
        fun section(t: String) { rows += MenuSheet.Row(t, header = true) }
        fun toggle(text: String, icon: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
            rows += MenuSheet.Row(text, value = onOff(get()), closeOnClick = false, icon = icon) { h ->
                set(!get()); h.setValue(onOff(get()))
            }
        }
        fun textRow(text: String, icon: Int, title: String, build: () -> String) {
            val index = rows.size
            rows += MenuSheet.Row(text, submenu = true, icon = icon) {
                onWorker(build) { content -> showText(title, content, index) }
            }
        }

        section("Medições")
        toggle("Painel de desempenho", R.drawable.ic_m_pulse, { prefs.showHud }) {
            prefs.showHud = it
            if (it) startHud() else { stopHud(); hud.visibility = View.GONE }
        }
        rows += MenuSheet.Row("Zerar medições", icon = R.drawable.ic_m_reset, closeOnClick = false) { h ->
            Diag.resetStats(); h.setValue("zerado")
        }
        run {
            val index = rows.size
            rows += MenuSheet.Row("Teste de carregamento", submenu = true, icon = R.drawable.ic_m_refresh) { loadBenchmark(index) }
        }
        textRow("Duração dos quadros", R.drawable.ic_m_columns, "Duração dos quadros") {
            "Quadros desde a última vez que as medições foram zeradas.\n" +
                "Com tela de ${"%.0f".format(Diag.refreshRate(this))} Hz, cada quadro tem ${"%.1f".format(1000 / Diag.refreshRate(this))} ms.\n\n" +
                Diag.histogram() + "\n\nOnde os travados gastaram tempo: " + Diag.jankBreakdown() +
                "\n\nAbertura: " + Diag.timeline()
        }

        section("Detectores")
        toggle("Detector de problemas (StrictMode)", R.drawable.ic_m_hint, { prefs.strictMode }) {
            prefs.strictMode = it; Diag.applyStrictMode(it)
        }
        toggle("Vigia da thread principal", R.drawable.ic_m_recent, { prefs.watchdog }) {
            prefs.watchdog = it; Diag.setWatchdog(it)
        }
        rows += MenuSheet.Row("Teste de botões", submenu = true, icon = R.drawable.ic_m_gamepad) {
            keyTester.start()
        }

        section("Relatórios")
        rows += MenuSheet.Row("Relatório completo", submenu = true, icon = R.drawable.ic_m_info) { showReport() }
        textRow("Ambiente do aparelho", R.drawable.ic_m_android, "Ambiente do aparelho") { DiagReports.environment(this) }
        textRow("Categorias (por que cada app caiu onde)", R.drawable.ic_m_category, "Categorias") {
            DiagReports.categories(this, allApps, prefs)
        }
        textRow("Cache de ícones", R.drawable.ic_m_grid, "Cache de ícones") { DiagReports.cache(this, allApps) }
        textRow("Registro de eventos", R.drawable.ic_m_sort, "Registro de eventos") {
            Diag.recent(250).joinToString("\n").ifEmpty { "(vazio)" }
        }
        textRow("Só problemas (erros, travadas)", R.drawable.ic_m_delete, "Só problemas") {
            Diag.problems().joinToString("\n").ifEmpty { "Nenhum problema registrado nesta sessão. 👍" }
        }
        textRow("Sessão anterior", R.drawable.ic_m_recent, "Registro da sessão anterior") {
            Diag.previousLog(this) ?: "(nenhum registro anterior)"
        }
        if (Diag.hasCrash) {
            val index = rows.size
            rows += MenuSheet.Row("Último travamento", value = "ver", danger = true, submenu = true, icon = R.drawable.ic_m_delete) {
                onWorker({ Diag.lastCrash(this) ?: "(nenhum)" }) { crash ->
                    sheet.text("Último travamento", crash, listOf(
                        MenuSheet.Row("Compartilhar") { share("Travamento PocketHome", crash) },
                        MenuSheet.Row("Salvar em arquivo") { saveToFile("pockethome-travamento", crash) },
                        MenuSheet.Row("Apagar", danger = true) { Diag.clearCrash(this); diagnosticsMenu() },
                        MenuSheet.Row("Voltar") { diagnosticsMenu(index) },
                    ))
                }
            }
        }

        section("Ferramentas")
        rows += MenuSheet.Row("Limpar cache de ícones", icon = R.drawable.ic_m_delete) {
            AppRepository.clearAll(this); Diag.log("Diag", "cache de ícones limpo"); loadApps()
            toast("Cache limpo, recarregando ícones")
        }
        sheet.show("Diagnóstico", rows, focus = focus, subtitle = "Ferramentas para achar bugs e lentidão")
    }

    /** Texto de um relatório com Compartilhar / Copiar / Salvar / Voltar. */
    private fun showText(title: String, content: String, backIndex: Int) {
        sheet.text(title, content, listOf(
            MenuSheet.Row("Compartilhar") { share("$title — PocketHome", content) },
            MenuSheet.Row("Copiar") { copy(title, content) },
            MenuSheet.Row("Salvar em arquivo") { saveToFile("pockethome-" + title.lowercase().replace(Regex("[^a-z0-9]+"), "-"), content) },
            MenuSheet.Row("Voltar") { diagnosticsMenu(backIndex) },
        ))
    }

    private fun copy(label: String, text: String) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
        toast("Copiado")
    }

    /** Salva um texto em arquivo (o usuário escolhe a pasta, ex.: Downloads). */
    private fun saveToFile(baseName: String, text: String) {
        pendingReport = text
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, "$baseName-$stamp.txt")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_SAVE_REPORT)
        } catch (e: Exception) {
            toast(getString(R.string.no_picker))
        }
    }

    /** Mede: lista de apps, leitura dos ícones do disco, e desenho do zero. */
    private fun loadBenchmark(backIndex: Int = 1) {
        toast("Medindo… pode levar alguns segundos")
        val px = iconPx()
        worker.execute {
            fun measure(): Long {
                val t0 = android.os.SystemClock.elapsedRealtime()
                AppRepository.queryAll(this, prefs, px)
                return android.os.SystemClock.elapsedRealtime() - t0
            }
            val warm = measure()                  // tudo em memória
            AppRepository.invalidate(null)
            val disk = measure()                  // lendo PNGs do disco
            AppRepository.clearAll(this)
            val cold = measure()                  // desenhando todos os ícones
            val apps = AppRepository.queryAll(this, prefs, px)
            val text = "Apps: ${apps.size}\n" +
                "Com cache em memória: $warm ms\n" +
                "Lendo do disco: $disk ms\n" +
                "Desenhando do zero: $cold ms\n\n" +
                "Memória: ${Diag.memoryLine()}"
            Diag.log("Teste", text.replace("\n", " | "))
            main.post {
                allApps = apps
                refreshGrid()
                sheet.text("Teste de carregamento", text, listOf(
                    MenuSheet.Row("Compartilhar") { share("Teste PocketHome", text) },
                    MenuSheet.Row("Copiar") { copy("Teste PocketHome", text) },
                    MenuSheet.Row("Voltar") { diagnosticsMenu(backIndex) },
                ))
            }
        }
    }

    /** Roda [work] fora da thread principal e entrega o resultado em [done] na thread principal. */
    private fun <T> onWorker(work: () -> T, done: (T) -> Unit) {
        worker.execute { val r = work(); main.post { done(r) } }
    }

    private fun showReport() {
        val extra = mapOf(
            "Apps (todos/visíveis)" to "${allApps.size}/${adapter.count}",
            "Aba" to tabLabel(currentTab()),
            "Categorias" to Category.entries.joinToString { "${it.label} ${tabCounts[it.name] ?: 0}" },
            "Ocultos" to prefs.hidden.size.toString(),
            "Papel de parede" to if (wallpaper.visibility == View.VISIBLE) "sim" else "não",
            "Painel / StrictMode / Vigia ligados" to "${prefs.showHud} / ${prefs.strictMode} / ${prefs.watchdog} (deixam o app um pouco mais lento)",
        )
        onWorker({ Diag.report(this, prefs, extra) }) { report -> showReportText(report) }
    }

    private fun showReportText(report: String) {
        sheet.text("Relatório", report, listOf(
            MenuSheet.Row("Compartilhar") { share("Relatório PocketHome", report) },
            MenuSheet.Row("Copiar") { copy("Relatório PocketHome", report) },
            MenuSheet.Row("Salvar em arquivo") { saveToFile("pockethome-relatorio", report) },
            MenuSheet.Row("Voltar") { diagnosticsMenu(10) },
        ), subtitle = "Compartilhe ou cole na conversa para análise")
    }

    private fun share(subject: String, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, text)
        startSafely(Intent.createChooser(send, subject))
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {}

    /** Girou a tela: refaz o cabeçalho e as colunas. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Diag.log("Tela", "girou: ${newConfig.screenWidthDp}×${newConfig.screenHeightDp} dp")
        sheet.dismiss()
        // Antes refazia toda a aparência (fundo, abas, recursos). Agora só o que depende da tela.
        updateHintsVisibility()
        grid.recomputeSpec()
        logNextFrame("girou → tela desenhada")
    }

    /** Registra quanto tempo até o próximo quadro ser desenhado. */
    private fun logNextFrame(what: String) {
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

    private fun updateHintsVisibility() {
        val wide = resources.configuration.screenWidthDp >= 600
        if (hints.childCount == 0) buildHints(hints)
        hints.visibility = if (prefs.showHints && wide) View.VISIBLE else View.GONE
    }

    private val packageReceiver = object : BroadcastReceiver() {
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

    private fun applyAppearance() {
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

        adapter.notifyDataSetChanged()
        applyAmbient()
        // Tamanho do ícone mudou: os bitmaps são refeitos no tamanho novo.
        if (loadedIconPx != 0 && loadedIconPx != iconPx()) loadApps()
    }

    private fun iconPx() = dp(prefs.iconSize.dp.toFloat()).toInt()


    /**
     * Grade: número de colunas escolhido (em pé / deitado) ou automático pelo tamanho do ícone.
     * As colunas dividem a largura toda, sem sobras nas laterais.
     */
    private fun layoutGrid() = grid.recomputeSpec()

    /** Chamado pela AutoGridView durante a medição, com a largura útil e a orientação reais. */
    private fun applyGridSpec(width: Int, height: Int, portrait: Boolean) {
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
            val fit = ((height / 3 - dp(prefs.spacing.dp.toFloat()).toInt() - dp(18f).toInt() - textPx) / k).toInt()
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
    private fun selectorDrawable(accent: Int): StateListDrawable {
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
    private fun buildHints(hints: LinearLayout) {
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

    private var tabCounts: Map<String, Int> = emptyMap()

    private fun tabLabel(id: String) = when (id) {
        Prefs.TAB_ALL -> "Todos"
        Prefs.TAB_FAV -> "Favoritos"
        else -> Category.entries.firstOrNull { it.name == id }?.label ?: id
    }

    /** Todos, Favoritos (se houver fixados) e as categorias que têm apps e não foram escondidas. */
    private fun availableTabs(): List<String> = buildList {
        val hiddenTabs = prefs.hiddenTabs
        add(Prefs.TAB_ALL)
        if ((tabCounts[Prefs.TAB_FAV] ?: 0) > 0 && Prefs.TAB_FAV !in hiddenTabs) add(Prefs.TAB_FAV)
        for (c in Category.entries) {
            if ((tabCounts[c.name] ?: 0) > 0 && c.name !in hiddenTabs) add(c.name)
        }
    }

    private fun currentTab(): String = prefs.tabId.takeIf { it in availableTabs() } ?: Prefs.TAB_ALL

    /** L1/R1 (ou tocar na aba): troca de aba, em ciclo. */
    private fun switchTab(direction: Int) {
        val list = availableTabs()
        val i = list.indexOf(currentTab())
        selectTab(list[(i + direction + list.size) % list.size], direction)
    }

    /** Deslizou o dedo: troca de aba; na primeira/última aba a grade só volta ao lugar. */
    private fun swipeTab(direction: Int) {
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

    private fun selectTab(tab: String, direction: Int = 0) {
        val current = currentTab()
        if (tab == current) return
        val list = availableTabs()
        val dir = if (direction != 0) direction else (list.indexOf(tab) - list.indexOf(current)).coerceIn(-1, 1)
        prefs.tabId = tab
        refreshGrid(null)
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

    private fun buildTabs() {
        tabs.removeAllViews()
        val accent = prefs.accent.color
        val current = currentTab()
        var selectedView: View? = null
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
                background = if (selected) GradientDrawable().apply {
                    cornerRadius = dp(20f)
                    setColor(Color.argb(0x33, Color.red(accent), Color.green(accent), Color.blue(accent)))
                } else getDrawable(R.drawable.chip_ripple)
                setOnClickListener { selectTab(tab) }
            }
            if (selected) selectedView = v
            tabs.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36f).toInt()).apply {
                marginEnd = dp(4f).toInt()
            })
        }
        // Com muitas abas, rola a barra para a aba atual ficar visível.
        selectedView?.let { v ->
            tabsScroll.post { tabsScroll.smoothScrollTo((v.left - dp(48f).toInt()).coerceAtLeast(0), 0) }
        }
    }

    private fun buttonColor(button: String) = when (button) {
        "A" -> 0xFF43A047.toInt()
        "B" -> 0xFFE53935.toInt()
        "X" -> 0xFF1E88E5.toInt()
        "Y" -> 0xFFFDD835.toInt()
        else -> 0x66FFFFFF
    }

    /** Aumenta levemente o app selecionado e devolve o anterior ao tamanho normal. */
    private fun highlight(pos: Int) {
        val old = adapter.selected
        adapter.selected = pos
        setHighlighted(old, false)
        if (adapter.highlightActive) {
            setHighlighted(pos, true)
            adapter.itemOrNull(pos)?.let { if (prefs.ambient == Prefs.Ambient.APP) setAmbient(it.color) }
        }
    }

    /** Liga/desliga o destaque (nome branco + ícone maior) de uma célula visível. */
    private fun setHighlighted(pos: Int, on: Boolean) {
        val cell = grid.getChildAt(pos - grid.firstVisiblePosition) ?: return
        cell.findViewById<TextView>(R.id.label)?.setTextColor(if (on) Color.WHITE else 0xD9FFFFFF.toInt())
        val box = cell.findViewById<View>(R.id.icon)?.parent as? View ?: return
        val scale = if (on && prefs.animations) AppAdapter.SELECTED_SCALE else 1f
        if (prefs.animations) box.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
        else { box.scaleX = scale; box.scaleY = scale }
    }

    // ================================================================ Fundo dinâmico

    private var ambientColor = Color.TRANSPARENT
    private var ambientAnim: android.animation.ValueAnimator? = null
    private var wallpaperColor: Int? = null
    private val ambientDrawable = GlowDrawable()
    private val backgroundDrawable = SmoothBackgroundDrawable(Color.BLACK, Color.BLACK)

    /** Aplica o modo do fundo dinâmico (desligado, cor do app ou do papel de parede). */
    private fun applyAmbient() {
        when (prefs.ambient) {
            Prefs.Ambient.OFF -> { ambient.visibility = View.GONE; return }
            Prefs.Ambient.WALLPAPER -> setAmbient(wallpaperColor ?: prefs.accent.color)
            Prefs.Ambient.APP -> setAmbient(adapter.itemOrNull(grid.selectedItemPosition)?.color ?: prefs.accent.color)
        }
        ambient.visibility = View.VISIBLE
    }

    /** Troca a cor do brilho com uma transição curta. */
    private fun setAmbient(target: Int) {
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
    private fun buildContinue() {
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
        val stray = currentFocus
        if (stray != null && stray !== grid && stray.tag !is AppEntry) {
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

    private inline fun onPress(event: KeyEvent, repeat: Boolean = false, action: () -> Unit) {
        if (event.action == KeyEvent.ACTION_DOWN && (repeat || event.repeatCount == 0)) action()
    }

    private fun select(pos: Int) {
        if (adapter.count == 0) return
        grid.setSelection(pos.coerceIn(0, adapter.count - 1))
        grid.requestFocus()
    }

    /** L2/R2: pula uma tela inteira de ícones. */
    private fun pageJump(direction: Int) {
        val cols = grid.numColumns.coerceAtLeast(1)
        val rows = (grid.childCount / cols).coerceAtLeast(1)
        select(grid.selectedItemPosition.coerceAtLeast(0) + direction * cols * rows)
    }

    // ================================================================ Apps

    private fun loadApps() {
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

    private fun refreshGrid(keep: ComponentName? = adapter.itemOrNull(grid.selectedItemPosition)?.component) {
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
        if (visible.isNotEmpty()) select(adapter.indexOf(keep).takeIf { it >= 0 } ?: 0)
    }

    private fun launch(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        launchApp(app, grid.getChildAt(pos - grid.firstVisiblePosition))
    }

    /** Abre o app; com animações ligadas, a tela cresce a partir do ícone. */
    private fun launchApp(app: AppEntry, source: View?) {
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

    private fun appMenu(pos: Int) {
        val app = adapter.itemOrNull(pos) ?: return
        appMenuFor(app, grid.getChildAt(pos - grid.firstVisiblePosition))
    }

    private fun appMenuFor(app: AppEntry, source: View?) {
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
    private fun categoryDialog(app: AppEntry) {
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
    private fun tabsDialog(index: Int) {
        val hidden = prefs.hiddenTabs.toMutableSet()
        val ids = listOf(Prefs.TAB_FAV) + Category.entries.map { it.name }
        sheet.show(
            "Abas",
            ids.map { id ->
                MenuSheet.Row(tabLabel(id), value = (tabCounts[id] ?: 0).toString(), checked = id !in hidden, closeOnClick = false) { h ->
                    if (id in hidden) hidden -= id else hidden += id
                    h.setChecked(id !in hidden)
                }
            },
            subtitle = "Abas sem apps não aparecem. \"Todos\" sempre aparece.",
            footer = MenuSheet.Row(getString(R.string.done)) {
                prefs.hiddenTabs = hidden; refreshGrid(); customizeMenu(index)
            },
            onCancel = { customizeMenu(index) },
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
            add(MenuSheet.Row(getString(R.string.customize), submenu = true, icon = R.drawable.ic_m_tune) { customizeMenu() })
            add(MenuSheet.Row(getString(R.string.choose_wallpaper), icon = R.drawable.ic_m_image) { pickWallpaper() })
            if (prefs.wallpaperUri != null) add(MenuSheet.Row(getString(R.string.remove_wallpaper), icon = R.drawable.ic_m_image) { removeWallpaper() })
            add(MenuSheet.Row(getString(R.string.hidden_apps), value = hiddenCount.takeIf { it > 0 }?.toString(), submenu = true,
                icon = R.drawable.ic_m_eyeoff) { hiddenAppsDialog() })
            add(MenuSheet.Row(getString(R.string.refresh), icon = R.drawable.ic_m_refresh) { AppRepository.invalidate(null); loadApps() })
            add(MenuSheet.Row(getString(R.string.choose_home), icon = R.drawable.ic_m_home) {
                if (!startSafely(Intent(Settings.ACTION_HOME_SETTINGS))) startSafely(Intent(Settings.ACTION_SETTINGS))
            })
            add(MenuSheet.Row(getString(R.string.android_settings), icon = R.drawable.ic_settings) { startSafely(Intent(Settings.ACTION_SETTINGS)) })
            add(MenuSheet.Row("Diagnóstico", value = if (Diag.hasCrash) "erro salvo" else null,
                submenu = true, icon = R.drawable.ic_m_pulse) { diagnosticsMenu() })
        }
        sheet.show(getString(R.string.app_name), rows, subtitle = "Versão ${versionName()}")
    }

    private fun versionName(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""

    private fun onOff(b: Boolean) = if (b) "Ligado" else "Desligado"

    /** Personalização em seções. Opções liga/desliga mudam na hora; listas abrem um submenu. */
    private fun customizeMenu(focus: Int = 1) {
        val rows = mutableListOf<MenuSheet.Row>()
        fun section(title: String) { rows += MenuSheet.Row(title, header = true) }
        fun toggleRow(text: String, icon: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
            rows += MenuSheet.Row(text, value = onOff(get()), closeOnClick = false, icon = icon) { h ->
                set(!get()); applyAppearance(); h.setValue(onOff(get()))
            }
        }
        fun <T> choiceRow(text: String, icon: Int, options: List<T>, current: T, label: (T) -> String, set: (T) -> Unit) {
            val index = rows.size
            rows += MenuSheet.Row(text, value = label(current), submenu = true, icon = icon) {
                choose(text, options, current, label, index, set)
            }
        }
        val colsLabel = { n: Int -> if (n == 0) "Automático" else "$n" }

        section("Aparência")
        choiceRow("Cor de destaque", R.drawable.ic_m_palette, Prefs.Accent.entries, prefs.accent, { it.label }) { prefs.accent = it }
        choiceRow("Fundo", R.drawable.ic_m_image, Prefs.Background.entries, prefs.background, { it.label }) { prefs.background = it }
        choiceRow("Fundo dinâmico", R.drawable.ic_m_glow, Prefs.Ambient.entries, prefs.ambient, { it.label }) { prefs.ambient = it }
        choiceRow("Formato dos ícones", R.drawable.ic_m_shape, Prefs.IconShape.entries, prefs.iconShape, { it.label }) {
            prefs.iconShape = it; loadApps()
        }
        choiceRow("Escurecer papel de parede", R.drawable.ic_m_dim, Prefs.Dim.entries, prefs.dim, { it.label }) { prefs.dim = it }
        toggleRow("Sombra nos ícones", R.drawable.ic_m_shadow, { prefs.iconShadow }) { prefs.iconShadow = it; loadApps() }
        toggleRow("Animações", R.drawable.ic_m_anim, { prefs.animations }) { prefs.animations = it }

        section("Grade")
        choiceRow("Tamanho dos ícones", R.drawable.ic_m_grid, Prefs.IconSize.entries, prefs.iconSize, { it.label }) { prefs.iconSize = it }
        choiceRow("Colunas (em pé)", R.drawable.ic_m_columns, listOf(0, 3, 4, 5, 6, 7), prefs.columnsPortrait, colsLabel) { prefs.columnsPortrait = it }
        choiceRow("Colunas (deitado)", R.drawable.ic_m_columns, listOf(0, 5, 6, 7, 8, 9, 10, 11, 12), prefs.columnsLandscape, colsLabel) { prefs.columnsLandscape = it }
        choiceRow("Espaço entre linhas", R.drawable.ic_m_spacing, Prefs.Spacing.entries, prefs.spacing, { it.label }) { prefs.spacing = it }
        toggleRow("Nomes dos apps", R.drawable.ic_m_label, { prefs.showLabels }) { prefs.showLabels = it }
        choiceRow("Tamanho dos nomes", R.drawable.ic_m_textsize, Prefs.TextSize.entries, prefs.textSize, { it.label }) { prefs.textSize = it }

        section("Abas e ordem")
        run {
            val index = rows.size
            val shown = Category.entries.count { it.name !in prefs.hiddenTabs && (tabCounts[it.name] ?: 0) > 0 }
            rows += MenuSheet.Row("Abas (categorias)", value = "$shown visíveis", submenu = true, icon = R.drawable.ic_m_tabs) { tabsDialog(index) }
        }
        choiceRow("Ordenar apps", R.drawable.ic_m_sort, Prefs.Sort.entries, prefs.sort, { it.label }) { prefs.sort = it; refreshGrid(null) }
        toggleRow("Fileira Continuar", R.drawable.ic_m_recent, { prefs.showContinue }) { prefs.showContinue = it; buildContinue() }

        section("Controles e tela")
        rows += MenuSheet.Row("Botão de confirmar", value = confirmLabel(), closeOnClick = false, icon = R.drawable.ic_m_gamepad) { h ->
            prefs.confirmWithB = !prefs.confirmWithB; applyAppearance(); h.setValue(confirmLabel())
        }
        toggleRow("Dicas dos botões (tela deitada)", R.drawable.ic_m_hint, { prefs.showHints }) { prefs.showHints = it }
        toggleRow("Tela cheia", R.drawable.ic_m_fullscreen, { prefs.fullscreen }) { prefs.fullscreen = it; applyFullscreen() }

        rows += MenuSheet.Row("", header = true)
        rows += MenuSheet.Row("Restaurar padrão", danger = true, submenu = true, icon = R.drawable.ic_m_reset) {
            resetDialog(rows.size - 1)
        }
        sheet.show(getString(R.string.customize), rows, focus = focus)
    }

    /** Restaurar: só a aparência, ou tudo como recém-instalado (com confirmação). */
    private fun resetDialog(index: Int) {
        sheet.show(
            "Restaurar padrão",
            listOf(
                MenuSheet.Row("Restaurar a aparência", icon = R.drawable.ic_m_palette) {
                    resetAppearanceNow(); toast("Aparência restaurada"); customizeMenu(index)
                },
                MenuSheet.Row("Restaurar tudo", danger = true, submenu = true, icon = R.drawable.ic_m_delete) {
                    sheet.show(
                        "Apagar tudo?",
                        listOf(
                            MenuSheet.Row("Apagar tudo", danger = true, icon = R.drawable.ic_m_delete) { resetEverythingNow() },
                            MenuSheet.Row("Cancelar") { resetDialog(index) },
                        ),
                        focus = 1,
                        subtitle = "Volta o PocketHome ao estado de recém-instalado: apaga fixados, ocultos, nomes, " +
                            "categorias escolhidas, histórico de uso, papel de parede e todas as configurações. Não dá para desfazer.",
                        onCancel = { resetDialog(index) },
                    )
                },
                MenuSheet.Row("Cancelar") { customizeMenu(index) },
            ),
            subtitle = "Aparência: cores, fundo, papel de parede, ícones, grade, abas e controles. " +
                "Seus apps fixados, ocultos, nomes e categorias continuam.",
            onCancel = { customizeMenu(index) },
        )
    }

    private fun resetAppearanceNow() {
        prefs.resetAppearance()
        if (prefs.wallpaperUri != null) removeWallpaper()
        applyAppearance()
        applyFullscreen()
        loadApps()
        Diag.log("Restaurar", "aparência")
    }

    private fun resetEverythingNow() {
        releaseWallpaperPermission()
        prefs.resetAll()
        getSharedPreferences("icon_colors", MODE_PRIVATE).edit().clear().apply()
        AppRepository.clearAll(this)
        wallpaperColor = null
        showWallpaper(null)
        stopHud(); hud.visibility = View.GONE
        Diag.applyStrictMode(false)
        applyAppearance()
        applyFullscreen()
        loadApps()
        Diag.log("Restaurar", "tudo")
        toast("PocketHome restaurado")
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
        wallpaperColor = null
        showWallpaper(null)
        applyAmbient()
    }

    private fun loadWallpaper(userPicked: Boolean = false) {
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

    private fun showWallpaper(bmp: Bitmap?) {
        wallpaper.setImageBitmap(bmp)
        wallpaper.visibility = if (bmp != null) View.VISIBLE else View.GONE
        dim.visibility = wallpaper.visibility
        adapter.shadow = bmp != null
        adapter.notifyDataSetChanged()
    }

    // ================================================================ Util

    private fun startSafely(intent: Intent): Boolean = runCatching {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_WALLPAPER = 1001
        private const val REQ_SAVE_REPORT = 1002
    }
}
