package com.pockethome

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.InputDevice
import android.view.WindowInsets
import java.io.File

/** Relatórios específicos do Diagnóstico. Todos devem rodar fora da thread principal. */
object DiagReports {

    /** Ambiente do aparelho: o que costuma explicar diferenças entre o RP6 e um celular. */
    fun environment(a: Activity): String = buildString {
        val res = a.resources
        val m = res.displayMetrics
        val c = res.configuration
        appendLine("=== Ambiente ===")
        appendLine("Aparelho: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}, ${Build.HARDWARE})")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), patch ${Build.VERSION.SECURITY_PATCH}")
        appendLine("Build: ${Build.DISPLAY}")
        appendLine("PocketHome: ${Diag.appVersion(a)}")
        val home = a.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
        appendLine("Launcher padrão: ${home ?: "nenhum (pergunta ao apertar Home)"}${if (home == a.packageName) " ✔" else ""}")
        appendLine()
        appendLine("— Tela —")
        appendLine("Resolução: ${m.widthPixels}×${m.heightPixels} px, ${c.screenWidthDp}×${c.screenHeightDp} dp, " +
            "densidade ${m.density} (${m.densityDpi} dpi)")
        appendLine("Taxa de atualização: ${Diag.refreshRate(a)} Hz")
        if (Build.VERSION.SDK_INT >= 30) a.display?.supportedModes?.let { modes ->
            appendLine("Modos: " + modes.joinToString { "${it.physicalWidth}×${it.physicalHeight}@${"%.0f".format(it.refreshRate)}" })
        }
        appendLine("Escala da fonte: ${c.fontScale}, idioma: ${c.locales[0]}")
        a.window.decorView.rootWindowInsets?.let { wi ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = wi.getInsets(WindowInsets.Type.systemBars())
                val cut = wi.getInsets(WindowInsets.Type.displayCutout())
                val gest = wi.getInsets(WindowInsets.Type.systemGestures())
                appendLine("Barras do sistema (esq/cima/dir/baixo): ${bars.left}/${bars.top}/${bars.right}/${bars.bottom} px")
                appendLine("Recorte da câmera: ${cut.left}/${cut.top}/${cut.right}/${cut.bottom} px")
                appendLine("Área de gestos: ${gest.left}/${gest.top}/${gest.right}/${gest.bottom} px")
            }
        }
        val nav = runCatching { Settings.Secure.getInt(a.contentResolver, "navigation_mode") }.getOrNull()
        appendLine("Navegação: " + when (nav) { 0 -> "3 botões"; 1 -> "2 botões"; 2 -> "gestos"; else -> "desconhecida" })
        appendLine()
        appendLine("— Sistema —")
        fun scale(key: String) = runCatching { Settings.Global.getFloat(a.contentResolver, key) }.getOrDefault(1f)
        appendLine("Escala de animações (janela/transição/duração): " +
            "${scale(Settings.Global.WINDOW_ANIMATION_SCALE)} / ${scale(Settings.Global.TRANSITION_ANIMATION_SCALE)} / " +
            "${scale(Settings.Global.ANIMATOR_DURATION_SCALE)}")
        val pm = a.getSystemService(PowerManager::class.java)
        appendLine("Economia de bateria: ${if (pm.isPowerSaveMode) "ligada" else "desligada"}")
        appendLine("Temperatura (estado térmico): " + when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "leve"
            PowerManager.THERMAL_STATUS_MODERATE -> "moderado"
            PowerManager.THERMAL_STATUS_SEVERE -> "severo"
            PowerManager.THERMAL_STATUS_CRITICAL -> "crítico"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "emergência"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "desligando"
            else -> "${pm.currentThermalStatus}"
        })
        val am = a.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        appendLine("Memória do aparelho: ${mi.availMem / 1_048_576} MB livres de ${mi.totalMem / 1_048_576} MB" +
            (if (mi.lowMemory) " (pouca memória!)" else "") + ", limite por app ${am.memoryClass} MB")
        val pss = am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid())).firstOrNull()?.totalPss ?: 0
        appendLine("Memória usada pelo PocketHome (PSS): ${pss / 1024} MB")
        // Só informativo (não reserva espaço), por isso usableSpace basta.
        @android.annotation.SuppressLint("UsableSpace")
        val free = a.cacheDir.usableSpace / 1_048_576
        appendLine("Espaço livre (armazenamento interno): $free MB")
        appendLine()
        appendLine("— Controles conectados —")
        InputDevice.getDeviceIds().toList().mapNotNull { id -> InputDevice.getDevice(id) }
            .filter { !it.isVirtual }
            .forEach { d ->
                val kinds = buildList {
                    if (d.supportsSource(InputDevice.SOURCE_GAMEPAD)) add("gamepad")
                    if (d.supportsSource(InputDevice.SOURCE_JOYSTICK)) add("analógico")
                    if (d.supportsSource(InputDevice.SOURCE_DPAD)) add("direcional")
                    if (d.supportsSource(InputDevice.SOURCE_TOUCHSCREEN)) add("tela de toque")
                    if (d.supportsSource(InputDevice.SOURCE_KEYBOARD) && d.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) add("teclado")
                }
                appendLine("• ${d.name} (${kinds.joinToString().ifEmpty { "outro" }}), vendor ${d.vendorId} produto ${d.productId}")
            }
    }

    /** Cada app, a categoria final e por que caiu nela (para corrigir a detecção). */
    fun categories(ctx: Context, apps: List<AppEntry>, prefs: Prefs): String = buildString {
        val pm = ctx.packageManager
        appendLine("=== Categorias (${apps.size} apps) ===")
        appendLine("Formato: Nome — categoria — motivo — pacote")
        val byCat = apps.groupBy { it.category }
        for (cat in Category.entries) {
            val list = byCat[cat] ?: continue
            appendLine()
            appendLine("■ ${cat.label} (${list.size})")
            for (app in list.sortedBy { it.label.lowercase() }) {
                val reason = if (prefs.categoryOverride(app.component) != null) "escolhida por você (automática seria ${app.autoCategory.label})"
                else runCatching {
                    Categorizer.explain(pm.getApplicationInfo(app.component.packageName, 0), app.originalLabel).second
                }.getOrDefault("?")
                appendLine("  ${app.label} — $reason — ${app.component.packageName}")
            }
        }
    }

    /** Cache de ícones: tamanho no disco, memória dos ícones e os mais lentos para desenhar. */
    fun cache(ctx: Context, apps: List<AppEntry>): String = buildString {
        val dir = File(ctx.cacheDir, "icons")
        val files = dir.listFiles().orEmpty()
        appendLine("=== Cache de ícones ===")
        appendLine("Arquivos no disco: ${files.size} (${files.sumOf { it.length() } / 1024} KB)")
        val bytes = apps.sumOf { it.icon.allocationByteCount.toLong() }
        appendLine("Ícones na memória: ${apps.size}, ${bytes / 1024} KB" +
            " (tipo: ${apps.firstOrNull()?.icon?.config ?: "-"})")
        appendLine("Tamanho de cada ícone: ${apps.firstOrNull()?.icon?.let { "${it.width}×${it.height} px" } ?: "-"}")
        appendLine("Contadores: ${Diag.cacheLine()}")
        appendLine("Última carga: ${Diag.lastLoadApps} apps em ${Diag.lastLoadMs} ms")
        if (Diag.slowIcons.isEmpty()) appendLine("Nenhum ícone demorou ≥ 20 ms para desenhar.")
        else {
            appendLine("Mais lentos para desenhar (≥ 20 ms):")
            Diag.slowIcons.entries.sortedByDescending { it.value }.take(10).forEach { appendLine("  ${it.key}: ${it.value} ms") }
        }
    }
}
