package com.pockethome

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ferramentas de diagnóstico do PocketHome:
 * - registro de eventos (últimos 400) com tempos de carregamento, giros de tela, erros;
 * - contadores do cache de ícones;
 * - medição de quadros (FPS, quadros travados, pior quadro);
 * - captura de travamentos (crash) salva em arquivo;
 * - StrictMode opcional (avisa trabalho pesado na thread principal);
 * - relatório completo em texto para compartilhar.
 */
object Diag {
    private const val MAX_LINES = 400
    private val lines = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    // Cache de ícones
    val iconMemHits = AtomicInteger()
    val iconDiskHits = AtomicInteger()
    val iconRenders = AtomicInteger()

    @Volatile var lastLoadMs = 0L
    @Volatile var lastLoadApps = 0
    @Volatile var gridInfo = "-"
    @Volatile var layoutPasses = 0
    @Volatile var skippedPasses = 0
    /** Algum menu aberto (para separar quadros do launcher dos quadros com menu por cima). */
    @Volatile var menuOpen = false

    /** Momento em que o processo começou (para medir a abertura). */
    @Volatile var appStart = 0L
    @Volatile var startupLogged = false

    // Linha do tempo da abertura (ms desde o início do processo)
    @Volatile var tActivity = 0L
    @Volatile var tFirstFrame = 0L
    @Volatile var tAppsLoaded = 0L
    @Volatile var tIconsShown = 0L

    /** Ícones que mais demoraram para desenhar (pacote → ms). */
    val slowIcons = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Existe travamento salvo? Lido fora da thread principal ao abrir o app. */
    @Volatile var hasCrash = false

    private val frameLock = Any()
    private val HIST_LIMITS = floatArrayOf(8.4f, 11.2f, 16.7f, 33.4f, 50f)
    private class FrameSeries {
        var frames = 0
        var jank = 0
        var worst = 0f
        var total = 0L
        var totalJank = 0L
        var dropped = 0L
        var lastSlowLog = 0L
        val phases = LongArray(8)
        val hist = LongArray(6)
        fun reset() {
            frames = 0; jank = 0; worst = 0f
            total = 0; totalJank = 0; dropped = 0; lastSlowLog = 0
            phases.fill(0); hist.fill(0)
        }
    }
    private val launcherFrames = FrameSeries()
    private val menuFrames = FrameSeries()
    private fun series(menu: Boolean) = if (menu) menuFrames else launcherFrames

    fun log(tag: String, msg: String) {
        val line = "${timeFmt.format(Date())} [$tag] $msg"
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
        android.util.Log.d("PocketHome", line)
    }

    fun error(tag: String, msg: String, t: Throwable? = null) =
        log(tag, "ERRO: $msg" + (t?.let { " — ${it.javaClass.simpleName}: ${it.message}" } ?: ""))

    fun recent(n: Int = MAX_LINES): List<String> = synchronized(lines) { lines.toList().takeLast(n) }

    inline fun <T> timed(tag: String, what: String, block: () -> T): T {
        val t0 = SystemClock.elapsedRealtime()
        val r = block()
        log(tag, "$what em ${SystemClock.elapsedRealtime() - t0} ms")
        return r
    }

    // ------------------------------------------------------------------ Crash

    private fun crashFile(ctx: Context) = File(ctx.filesDir, "ultimo_crash.txt")

    fun installCrashHandler(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                crashFile(app).writeText(
                    "Data: ${Date()}\nThread: ${thread.name}\nVersão: ${appVersion(app)}\n\n$sw\n\nÚltimos eventos:\n" +
                        recent(60).joinToString("\n")
                )
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Lê o arquivo de travamento. Chame fora da thread principal. */
    fun lastCrash(ctx: Context): String? = crashFile(ctx).takeIf { it.exists() }?.readText()
    fun clearCrash(ctx: Context) { crashFile(ctx).delete(); hasCrash = false }
    fun checkCrash(ctx: Context) { hasCrash = crashFile(ctx).exists() }

    // ------------------------------------------------------------------ StrictMode

    private val strictExecutor = Executors.newSingleThreadExecutor()

    fun applyStrictMode(enabled: Boolean) {
        if (enabled) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectAll()
                    .penaltyListener(strictExecutor) { v -> log("StrictMode", describe(v)) }
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .detectActivityLeaks()
                    .penaltyListener(strictExecutor) { v -> log("StrictMode", "VM: ${v.javaClass.simpleName}") }
                    .build()
            )
            log("StrictMode", "ligado")
        } else {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX)
            StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX)
        }
    }

    /** Mostra onde aconteceu: até 3 linhas do nosso código, ou as 2 primeiras do Android. */
    private fun describe(v: Throwable): String {
        val ours = v.stackTrace.filter { it.className.startsWith("com.pockethome") && !it.className.contains("Diag") }
        val where = (if (ours.isNotEmpty()) ours.take(3) else v.stackTrace.take(2))
            .joinToString(" ← ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        return "${v.javaClass.simpleName} em $where"
    }

    // ------------------------------------------------------------------ Quadros

    private val PHASES = arrayOf(
        "entrada" to FrameMetrics.INPUT_HANDLING_DURATION,
        "animação" to FrameMetrics.ANIMATION_DURATION,
        "layout" to FrameMetrics.LAYOUT_MEASURE_DURATION,
        "desenho" to FrameMetrics.DRAW_DURATION,
        "sincronia" to FrameMetrics.SYNC_DURATION,
        "GPU" to FrameMetrics.COMMAND_ISSUE_DURATION,
        "troca" to FrameMetrics.SWAP_BUFFERS_DURATION,
        "atraso" to FrameMetrics.UNKNOWN_DELAY_DURATION,
    )

    private data class FrameObserver(val window: Window, val listener: Window.OnFrameMetricsAvailableListener)
    private val observers = mutableMapOf<Boolean, FrameObserver>() // acessado na thread principal
    private val frameHandler by lazy { Handler(Looper.getMainLooper()) }

    /** As duas janelas têm métricas separadas; amostras perdidas nunca contam como quadros rápidos. */
    fun startFrameMetrics(activity: Activity, window: Window = activity.window, menu: Boolean = false) {
        if (observers[menu]?.window === window) return
        stopFrameMetrics(menu)
        val state = series(menu)
        val listener = object : Window.OnFrameMetricsAvailableListener {
            override fun onFrameMetricsAvailable(source: Window, metrics: FrameMetrics, dropped: Int) {
                if (observers[menu]?.listener !== this) return
                val first = metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L
                val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
                val deadline = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE) else -1L
                val interval = if (deadline > 0L) deadline else (1_000_000_000.0 / refreshRate(activity)).toLong()
                val budgetNs = interval + interval / 2
                val slow = synchronized(frameLock) {
                    state.dropped += dropped.coerceAtLeast(0)
                    if (first || total < 0) return
                    state.frames++; state.total++
                    val ms = total / 1_000_000f
                    if (ms > state.worst) state.worst = ms
                    state.hist[HIST_LIMITS.indexOfFirst { ms < it }.let { if (it < 0) HIST_LIMITS.size else it }]++
                    if (total <= budgetNs) return
                    state.jank++; state.totalJank++
                    val parts = LongArray(PHASES.size) { i -> metrics.getMetric(PHASES[i].second).coerceAtLeast(0) }
                    parts.forEachIndexed { i, v -> state.phases[i] += v }
                    val now = SystemClock.elapsedRealtime()
                    if (total <= interval * 2 || now - state.lastSlowLog <= 250) return
                    state.lastSlowLog = now
                    parts
                }
                val top = slow.indices.sortedByDescending { slow[it] }.take(3)
                    .joinToString(", ") { "${PHASES[it].first} ${"%.1f".format(slow[it] / 1e6)}" }
                val outside = (total - slow.sum()) / 1e6
                val gpu = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.GPU_DURATION) / 1e6 else -1.0
                log("Quadro", "${if (menu) "menu" else "grade"} lento ${"%.1f".format(total / 1e6)} ms ($top" +
                    (if (outside > 5) ", fora das fases ${"%.1f".format(outside)}" else "") +
                    (if (gpu >= 0) ", GPU real ${"%.1f".format(gpu)}" else "") + ")")
            }
        }
        window.addOnFrameMetricsAvailableListener(listener, frameHandler)
        observers[menu] = FrameObserver(window, listener)
    }

    fun refreshRate(activity: Activity): Float =
        (if (Build.VERSION.SDK_INT >= 30) activity.display?.refreshRate ?: 60f
        else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay.refreshRate).let {
            if (it.isFinite() && it > 0) it else 60f
        }

    fun stopFrameMetrics(menu: Boolean = false, window: Window? = null) {
        val active = observers[menu] ?: return
        if (window != null && active.window !== window) return
        observers.remove(menu)
        runCatching { active.window.removeOnFrameMetricsAvailableListener(active.listener) }
    }

    /** Lê e zera os contadores da janela de tempo atual (só grade, para o painel). */
    fun takeFrameWindow(): Triple<Int, Int, Float> = synchronized(frameLock) {
        val s = launcherFrames
        Triple(s.frames, s.jank, s.worst).also { s.frames = 0; s.jank = 0; s.worst = 0f }
    }

    fun frameSummary(menu: Boolean = false): String {
        val (total, jank, dropped) = synchronized(frameLock) {
            val s = series(menu)
            Triple(s.total, s.totalJank, s.dropped)
        }
        if (total == 0L) return "sem quadros medidos · amostras perdidas: $dropped"
        val pct = "%.2f".format(jank * 100.0 / total)
        return "$total quadros · $jank travados ($pct%) · amostras perdidas: $dropped"
    }

    fun histogram(menu: Boolean = false): String {
        val hist = synchronized(frameLock) { series(menu).hist.clone() }
        val total = hist.sum()
        if (total == 0L) return "sem dados (ligue o painel de desempenho)"
        val names = listOf("< 8,4 ms", "8,4–11,2", "11,2–16,7", "16,7–33,4", "33,4–50", "≥ 50 ms")
        return names.indices.joinToString("\n") { i ->
            val pct = hist[i] * 100.0 / total
            "  ${names[i].padEnd(9)} ${"█".repeat((pct / 4).toInt().coerceAtMost(25)).padEnd(25)} ${"%.1f".format(pct)}% (${hist[i]})"
        }
    }

    /** Zera todas as medições, para um teste limpo. */
    fun resetStats() {
        synchronized(frameLock) { launcherFrames.reset(); menuFrames.reset() }
        iconMemHits.set(0); iconDiskHits.set(0); iconRenders.set(0)
        layoutPasses = 0; slowIcons.clear(); mainBlocks = 0; worstBlockMs = 0
        log("Diag", "medições zeradas")
    }

    // ------------------------------------------------------------------ Vigia da thread principal

    @Volatile var mainBlocks = 0
    @Volatile var worstBlockMs = 0L
    @Volatile private var watchdog: Thread? = null

    /**
     * Detector de travamento: uma thread separada "cutuca" a thread principal a cada 100 ms.
     * Se ela não responder em 300 ms, registra quanto tempo ficou presa e onde (pilha de chamadas).
     */
    fun setWatchdog(enabled: Boolean) {
        watchdog?.interrupt(); watchdog = null
        if (!enabled) return
        val main = Handler(Looper.getMainLooper())
        val t = Thread({
            var lastPong = SystemClock.uptimeMillis()
            val ping = Runnable { lastPong = SystemClock.uptimeMillis() }
            var blockedSince = 0L
            var reported = false
            try {
                while (!Thread.currentThread().isInterrupted) {
                    main.post(ping)
                    Thread.sleep(100)
                    val late = SystemClock.uptimeMillis() - lastPong
                    if (late > 300) {
                        if (blockedSince == 0L) blockedSince = lastPong
                        if (!reported) {
                            reported = true
                            val stack = Looper.getMainLooper().thread.stackTrace
                            val ours = stack.filter { it.className.startsWith("com.pockethome") && !it.className.contains("Diag") }
                            val where = (if (ours.isNotEmpty()) ours.take(3) else stack.take(3))
                                .joinToString(" ← ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                            log("Vigia", "thread principal presa há $late ms em $where")
                        }
                    } else if (blockedSince != 0L) {
                        val dur = lastPong - blockedSince
                        mainBlocks++
                        if (dur > worstBlockMs) worstBlockMs = dur
                        log("Vigia", "liberou depois de ~$dur ms")
                        blockedSince = 0L; reported = false
                    }
                }
            } catch (_: InterruptedException) { }
        }, "vigia")
        t.isDaemon = true
        t.priority = Thread.MIN_PRIORITY
        t.start()
        watchdog = t
        log("Vigia", "ligado")
    }

    // ------------------------------------------------------------------ Sessão anterior

    private fun logFile(ctx: Context) = File(ctx.filesDir, "registro.txt")
    private fun previousLogFile(ctx: Context) = File(ctx.filesDir, "registro_anterior.txt")

    /** Na abertura: o registro da última sessão vira "sessão anterior". Fora da thread principal. */
    fun rotateLog(ctx: Context) {
        runCatching { logFile(ctx).takeIf { it.exists() }?.renameTo(previousLogFile(ctx)) }
    }

    /** Salva o registro atual (chamado ao sair do launcher). Fora da thread principal. */
    fun saveLog(ctx: Context) {
        runCatching { logFile(ctx).writeText(recent().joinToString("\n")) }
    }

    fun previousLog(ctx: Context): String? = previousLogFile(ctx).takeIf { it.exists() }?.readText()

    /** Só erros, avisos do StrictMode, travamentos e quadros lentos. */
    fun problems(): List<String> = recent().filter { l ->
        "ERRO" in l || "[StrictMode]" in l || "[Vigia]" in l || "[Quadro]" in l
    }

    fun timeline(): String =
        if (tActivity == 0L) "sem dados"
        else "processo → tela criada ${tActivity} ms → 1º quadro ${tFirstFrame} ms → apps carregados ${tAppsLoaded} ms → primeiro desenho dos ícones ${if (tIconsShown > 0) "$tIconsShown ms" else "pendente"}"

    /** Em que fase os quadros travados gastaram tempo, em %. */
    fun jankBreakdown(menu: Boolean = false): String {
        val jankPhases = synchronized(frameLock) { series(menu).phases.clone() }
        val sum = jankPhases.sum()
        if (sum == 0L) return "sem dados (ligue o painel de desempenho)"
        return PHASES.indices.sortedByDescending { jankPhases[it] }
            .filter { jankPhases[it] * 100 / sum >= 3 }
            .joinToString(" · ") { "${PHASES[it].first} ${jankPhases[it] * 100 / sum}%" }
    }

    fun memoryLine(): String {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / 1_048_576
        val max = rt.maxMemory() / 1_048_576
        val native = Debug.getNativeHeapAllocatedSize() / 1_048_576
        return "Java $used/$max MB · nativo $native MB"
    }

    fun cacheLine() = "memória ${iconMemHits.get()} · disco ${iconDiskHits.get()} · desenhados ${iconRenders.get()}"

    // ------------------------------------------------------------------ Relatório

    fun appVersion(ctx: Context): String = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "${pi.versionName} (${pi.longVersionCode})"
    }.getOrDefault("?")

    fun report(activity: Activity, prefs: Prefs, extra: Map<String, String>): String {
        val m = activity.resources.displayMetrics
        val c = activity.resources.configuration
        return buildString {
            appendLine("=== Relatório PocketHome ===")
            appendLine("Data: ${Date()}")
            appendLine("Versão: ${appVersion(activity)}")
            appendLine("Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Tela: ${m.widthPixels}×${m.heightPixels} px, densidade ${m.density} (${m.densityDpi} dpi), " +
                "${c.screenWidthDp}×${c.screenHeightDp} dp, ${refreshRate(activity)} Hz")
            appendLine("Orientação: ${if (c.orientation == 1) "em pé" else "deitado"}")
            appendLine("Memória: ${memoryLine()}")
            appendLine("Cache de ícones: ${cacheLine()}")
            appendLine("Última carga: $lastLoadApps apps em $lastLoadMs ms")
            appendLine("Grade: $gridInfo (montagens: $layoutPasses, medições provisórias ignoradas: $skippedPasses)")
            for ((menu, label) in listOf(false to "Grade", true to "Menu")) {
                appendLine("$label: ${frameSummary(menu)}")
                appendLine("Onde os travados gastaram tempo: ${jankBreakdown(menu)}")
                appendLine("Duração dos quadros:")
                appendLine(histogram(menu))
            }
            appendLine("Thread principal presa (vigia): $mainBlocks vezes, pior ${worstBlockMs} ms")
            appendLine("Abertura: ${timeline()}")
            if (slowIcons.isNotEmpty()) appendLine("Ícones mais lentos: " +
                slowIcons.entries.sortedByDescending { it.value }.take(5).joinToString { "${it.key} ${it.value} ms" })
            extra.forEach { (k, v) -> appendLine("$k: $v") }
            appendLine()
            appendLine("--- Configurações ---")
            prefs.dump().forEach { appendLine(it) }
            appendLine()
            lastCrash(activity)?.let {
                appendLine("--- Último travamento ---")
                appendLine(it)
                appendLine()
            }
            appendLine("--- Eventos recentes ---")
            recent(150).forEach { appendLine(it) }
        }
    }
}
