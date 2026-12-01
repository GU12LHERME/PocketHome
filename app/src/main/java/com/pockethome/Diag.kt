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

    /** Existe travamento salvo? Lido fora da thread principal ao abrir o app. */
    @Volatile var hasCrash = false

    // Quadros
    @Volatile var frames = 0
    @Volatile var jankFrames = 0
    @Volatile var worstFrameMs = 0f
    private var totalFrames = 0L
    private var totalJank = 0L
    /** Soma do tempo de cada fase nos quadros travados, para saber o que mais pesa. */
    private val jankPhases = LongArray(8) // uma posição por fase em PHASES
    private var lastSlowLog = 0L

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

    private var frameListener: Window.OnFrameMetricsAvailableListener? = null
    private val frameHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Mede cada quadro desenhado. Um quadro "travado" passa de 1,5× o tempo da taxa da tela. */
    fun startFrameMetrics(activity: Activity) {
        if (frameListener != null) return
        val refresh = refreshRate(activity)
        val budgetNs = (1_000_000_000f / refresh * 1.5f).toLong()
        val l = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            // Primeiro quadro da janela sempre é lento (criação); não conta.
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            frames++; totalFrames++
            val ms = total / 1_000_000f
            if (ms > worstFrameMs) worstFrameMs = ms
            if (total > budgetNs) {
                jankFrames++; totalJank++
                val parts = LongArray(PHASES.size) { i -> metrics.getMetric(PHASES[i].second).coerceAtLeast(0) }
                parts.forEachIndexed { i, v -> jankPhases[i] += v }
                // Quadros muito lentos (> 2× o normal) vão para o registro, no máximo 4 por segundo.
                val now = SystemClock.elapsedRealtime()
                if (total > budgetNs * 4 / 3 && now - lastSlowLog > 250) {
                    lastSlowLog = now
                    val top = parts.indices.sortedByDescending { parts[it] }.take(3)
                        .joinToString(", ") { "${PHASES[it].first} ${"%.1f".format(parts[it] / 1e6)}" }
                    val outside = (total - parts.sum()) / 1e6
                    val gpu = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.GPU_DURATION) / 1e6 else -1.0
                    log("Quadro", "lento ${"%.1f".format(ms)} ms ($top" +
                        (if (outside > 5) ", fora das fases ${"%.1f".format(outside)}" else "") +
                        (if (gpu >= 0) ", GPU real ${"%.1f".format(gpu)}" else "") +
                        (if (menuOpen) ", menu aberto" else "") + ")")
                }
            }
        }
        activity.window.addOnFrameMetricsAvailableListener(l, frameHandler)
        frameListener = l
    }

    fun refreshRate(activity: Activity): Float =
        if (Build.VERSION.SDK_INT >= 30) activity.display?.refreshRate ?: 60f
        else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay.refreshRate

    fun stopFrameMetrics(activity: Activity) {
        frameListener?.let { runCatching { activity.window.removeOnFrameMetricsAvailableListener(it) } }
        frameListener = null
    }

    /** Lê e zera os contadores da janela de tempo atual (para o painel). */
    fun takeFrameWindow(): Triple<Int, Int, Float> {
        val r = Triple(frames, jankFrames, worstFrameMs)
        frames = 0; jankFrames = 0; worstFrameMs = 0f
        return r
    }

    /** Em que fase os quadros travados gastaram tempo, em %. */
    fun jankBreakdown(): String {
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
            appendLine("Quadros medidos: $totalFrames, travados: $totalJank" +
                (if (totalFrames > 0) " (${totalJank * 100 / totalFrames}%)" else ""))
            appendLine("Onde os travados gastaram tempo: ${jankBreakdown()}")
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
