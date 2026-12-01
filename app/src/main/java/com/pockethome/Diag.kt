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

    // Quadros
    @Volatile var frames = 0
    @Volatile var jankFrames = 0
    @Volatile var worstFrameMs = 0f
    private var totalFrames = 0L
    private var totalJank = 0L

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

    fun lastCrash(ctx: Context): String? = crashFile(ctx).takeIf { it.exists() }?.readText()
    fun clearCrash(ctx: Context) { crashFile(ctx).delete() }

    // ------------------------------------------------------------------ StrictMode

    private val strictExecutor = Executors.newSingleThreadExecutor()

    fun applyStrictMode(enabled: Boolean) {
        if (enabled) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectAll()
                    .penaltyListener(strictExecutor) { v ->
                        log("StrictMode", (v.javaClass.simpleName) + " — " +
                            (v.stackTrace.firstOrNull { it.className.startsWith("com.pockethome") }?.toString() ?: "?"))
                    }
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

    // ------------------------------------------------------------------ Quadros

    private var frameListener: Window.OnFrameMetricsAvailableListener? = null
    private val frameHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Mede cada quadro desenhado. Um quadro "travado" passa de 1,5× o tempo da taxa da tela. */
    fun startFrameMetrics(activity: Activity) {
        if (frameListener != null) return
        val refresh = refreshRate(activity)
        val budgetNs = (1_000_000_000f / refresh * 1.5f).toLong()
        val l = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            frames++; totalFrames++
            if (total > budgetNs) { jankFrames++; totalJank++ }
            val ms = total / 1_000_000f
            if (ms > worstFrameMs) worstFrameMs = ms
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
            appendLine("Grade: $gridInfo (passadas de layout: $layoutPasses)")
            appendLine("Quadros desde a abertura: $totalFrames, travados: $totalJank")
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
