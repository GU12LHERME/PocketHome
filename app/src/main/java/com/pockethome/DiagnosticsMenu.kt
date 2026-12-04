package com.pockethome

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View

/* Menu Avançado (diagnóstico) e seus relatórios (separado do MainActivity para organizar). */
internal fun MainActivity.diagnosticsMenu(focus: Int = 1) {
    val rows = mutableListOf<MenuSheet.Row>()
    fun section(t: String) { rows += MenuSheet.Row(t, header = true) }
    fun toggle(text: String, icon: Int, get: () -> Boolean, set: (Boolean) -> Unit) {
        rows += MenuSheet.Row(text, toggle = get(), closeOnClick = false, icon = icon) { h ->
            set(!get()); h.setToggle(get())
        }
    }
    fun textRow(text: String, icon: Int, title: String, build: () -> String) {
        val index = rows.size
        rows += MenuSheet.Row(text, submenu = true, icon = icon, async = true) {
            onWorker(build) { content -> showText(title, content) }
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
    rows += MenuSheet.Row("Teste de carregamento", submenu = true, icon = R.drawable.ic_m_refresh, async = true) { loadBenchmark() }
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
    rows += MenuSheet.Row("Relatório completo", submenu = true, icon = R.drawable.ic_m_info, async = true) { showReport() }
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
        rows += MenuSheet.Row("Último travamento", value = "ver", danger = true, submenu = true, icon = R.drawable.ic_m_delete, async = true) {
            onWorker({ Diag.lastCrash(this) ?: "(nenhum)" }) { crash ->
                sheet.text("Último travamento", crash, listOf(
                    MenuSheet.Row("Compartilhar") { share("Travamento PocketHome", crash) },
                    MenuSheet.Row("Salvar em arquivo") { saveToFile("pockethome-travamento", crash) },
                    MenuSheet.Row("Apagar", danger = true) { Diag.clearCrash(this); sheet.back() },
                    MenuSheet.Row(getString(R.string.back)) { sheet.back() },
                ))
            }
        }
    }

    section("Ferramentas")
    rows += MenuSheet.Row("Limpar cache de ícones", icon = R.drawable.ic_m_delete) {
        AppRepository.clearAll(this); Diag.log("Diag", "cache de ícones limpo"); loadApps()
        toast("Cache limpo, recarregando ícones")
    }
    sheet.show(getString(R.string.advanced), rows, focus = focus, subtitle = getString(R.string.advanced_subtitle), grid = true,
        reopen = { diagnosticsMenu(it) })
}

/** Texto de um relatório com Compartilhar / Copiar / Salvar / Voltar. */
internal fun MainActivity.showText(title: String, content: String) {
    sheet.text(title, content, listOf(
        MenuSheet.Row("Compartilhar") { share("$title — PocketHome", content) },
        MenuSheet.Row("Copiar", closeOnClick = false) { copy(title, content) },
        MenuSheet.Row("Salvar em arquivo") { saveToFile("pockethome-" + title.lowercase().replace(Regex("[^a-z0-9]+"), "-"), content) },
        MenuSheet.Row(getString(R.string.back)) { sheet.back() },
    ))
}

internal fun MainActivity.copy(label: String, text: String) {
    val cm = getSystemService(android.content.ClipboardManager::class.java)
    cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    toast("Copiado")
}

/** Salva um texto em arquivo (o usuário escolhe a pasta, ex.: Downloads). */
internal fun MainActivity.saveToFile(baseName: String, text: String) {
    pendingReport = text
    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TITLE, "$baseName-$stamp.txt")
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, MainActivity.REQ_SAVE_REPORT)
    } catch (e: Exception) {
        toast(getString(R.string.no_picker))
    }
}

/** Mede: lista de apps, leitura dos ícones do disco, e desenho do zero. */
internal fun MainActivity.loadBenchmark() {
    toast("Medindo… pode levar alguns segundos")
    val px = iconPx()
    val showBenchmark = sheet.guardAsyncResult<String> { text ->
        sheet.text("Teste de carregamento", text, listOf(
            MenuSheet.Row("Compartilhar") { share("Teste PocketHome", text) },
            MenuSheet.Row("Copiar", closeOnClick = false) { copy("Teste PocketHome", text) },
            MenuSheet.Row(getString(R.string.back)) { sheet.back() },
        ))
    }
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
            showBenchmark(text)
        }
    }
}

/** Roda [work] fora da thread principal e entrega o resultado em [done] na thread principal. */
internal fun MainActivity.showReport() {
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

internal fun MainActivity.showReportText(report: String) {
    sheet.text("Relatório", report, listOf(
        MenuSheet.Row("Compartilhar") { share("Relatório PocketHome", report) },
        MenuSheet.Row("Copiar", closeOnClick = false) { copy("Relatório PocketHome", report) },
        MenuSheet.Row("Salvar em arquivo") { saveToFile("pockethome-relatorio", report) },
        MenuSheet.Row(getString(R.string.back)) { sheet.back() },
    ), subtitle = "Compartilhe ou cole na conversa para análise")
}

internal fun MainActivity.share(subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, text)
    startSafely(Intent.createChooser(send, subject))
}
