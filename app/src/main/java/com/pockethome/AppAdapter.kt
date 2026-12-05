package com.pockethome

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.security.MessageDigest
import java.text.Collator
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Um app instalado. [originalLabel] é o nome do sistema; [label] pode ser o nome personalizado. */
data class AppEntry(
    val originalLabel: String,
    val label: String,
    val component: ComponentName,
    val icon: Bitmap,
    val pinned: Boolean,
    /** Categoria detectada automaticamente. */
    val autoCategory: Category,
    /** Categoria final, já com a correção manual do usuário. */
    val category: Category,
    /** Cor principal do ícone (para o fundo dinâmico). */
    val color: Int,
    val haloSource: HaloSource? = null,
)

/** Receita leve para refazer a máscara usando a mesma silhueta, sem guardar o bitmap no catálogo. */
class HaloSource(val key: String, val info: android.content.pm.ResolveInfo,
                 val px: Int, val shape: Prefs.IconShape) {
    override fun equals(other: Any?) = other is HaloSource && key == other.key
    override fun hashCode() = key.hashCode()
}

object AppRepository {
    /*
     * Desempenho: os ícones do Android (adaptativos) são caros de desenhar a cada quadro,
     * principalmente com dezenas na tela. Aqui cada ícone é desenhado UMA vez num bitmap do
     * tamanho exato e guardado em memória e em disco (cache/icons). Nas próximas aberturas
     * o launcher só lê os PNGs prontos, sem consultar o ícone de cada app.
     */
    private const val DISK_LIMIT = 32L * 1024 * 1024
    private const val TOUCH_INTERVAL_MS = 3_600_000L
    private val bitmapCache = CostCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 12).coerceIn(4L * 1024 * 1024, 24L * 1024 * 1024),
    ) { it.allocationByteCount.toLong() }
    private val glowCache = CostCache<String, Bitmap>(6L * 1024 * 1024) { it.allocationByteCount.toLong() }
    private val glowWorker = java.util.concurrent.ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "brilho-icone").apply { priority = Thread.NORM_PRIORITY - 1 }
    }.apply { removeOnCancelPolicy = true }
    private val glowMain by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    internal fun requestGlow(context: Context, source: HaloSource, deliver: (Bitmap?) -> Unit): java.util.concurrent.Future<*>? {
        glowCache[source.key]?.let { deliver(it); return null }
        val pm = context.applicationContext.packageManager
        return glowWorker.schedule(Runnable {
            val result = glowCache[source.key] ?: runCatching {
                val plain = IconRenderer.render(source.info.loadIcon(pm), source.px, source.shape)
                try { IconRenderer.selectionGlow(plain) } finally { plain.recycle() }
            }.onFailure { Diag.error("Ícones", "falha ao preparar brilho", it) }
                .getOrNull()?.also { glowCache[source.key] = it }
            glowMain.post { deliver(result) }
        }, 0L, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private val labelCache = ConcurrentHashMap<String, String>()

    /** Ícones são lidos/desenhados em paralelo (até 4 de cada vez). */
    private val pool = Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
    ) { r -> Thread(r, "icones").apply { priority = Thread.NORM_PRIORITY - 1 } }


    fun invalidate(packageName: String?) {
        if (packageName == null) {
            bitmapCache.clear(); glowCache.clear(); labelCache.clear(); return
        }
        bitmapCache.removeMatching { it.startsWith("$packageName/") }
        glowCache.removeMatching { it.startsWith("$packageName/") }
        labelCache.keys.removeAll { it.startsWith("$packageName/") }
    }

    /** Limpa o cache de ícones da memória e do disco (ferramenta de diagnóstico). */
    fun clearAll(context: Context) {
        invalidate(null)
        File(context.cacheDir, "icons").deleteRecursively()
        context.getSharedPreferences("icon_colors", Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** Todos os apps abríveis (inclui ocultos), sem o próprio launcher. Roda fora da thread principal. */
    fun queryAll(context: Context, prefs: Prefs, iconPx: Int): List<AppEntry> {
        val shape = prefs.iconShape
        val shadow = prefs.iconShadow
        // Cor principal de cada ícone, guardada junto do cache (bitmaps de hardware não podem ser lidos).
        val colors = context.getSharedPreferences("icon_colors", Context.MODE_PRIVATE)
        val newColors = ConcurrentHashMap<String, Int>()
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pinned = prefs.pinned.toSet()
        // Correções "jogo/app" da v1.5: aplicadas uma última vez e convertidas em categoria (abaixo).
        val forcedGames = prefs.legacyForcedGames
        val forcedApps = prefs.legacyForcedApps
        val migrated = ConcurrentHashMap<String, Category>()
        val dir = File(context.cacheDir, "icons").apply { mkdirs() }
        val usedFiles = ConcurrentHashMap.newKeySet<String>()

        val infos = pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }

        val tasks = infos.map { ri ->
            Callable {
                val info = ri.activityInfo
                val ai = info.applicationInfo
                val component = ComponentName(info.packageName, info.name)
                val key = component.flattenToString()
                // A data do APK muda quando o app é atualizado: vira parte da chave do cache.
                val stamp = runCatching { File(ai.sourceDir).lastModified() }.getOrDefault(0L)
                val cacheKey = "$key|$stamp|$iconPx|${shape.name}|${if (shadow) "s" else "-"}"
                val fileName = sha1(cacheKey) + ".png"
                val glowKey = "$key|$stamp|$iconPx|${shape.name}"
                usedFiles += fileName
                val file = File(dir, fileName)
                val lastAccess = file.lastModified()
                if (lastAccess > 0 && System.currentTimeMillis() - lastAccess >= TOUCH_INTERVAL_MS)
                    file.setLastModified(System.currentTimeMillis())

                val icon = bitmapCache[cacheKey]?.also { Diag.iconMemHits.incrementAndGet() } ?: run {
                    // Bitmaps de hardware ficam direto na memória da GPU: não precisam ser enviados
                    // na hora de desenhar (eram os quadros lentos de "GPU real" ao rolar a grade).
                    // Se o aparelho não aceitar bitmap de hardware, lê normal (senão redesenharia sempre).
                    val fromDisk = if (file.exists())
                        BitmapFactory.decodeFile(file.path, hwOptions.get()) ?: BitmapFactory.decodeFile(file.path)
                    else null
                    val bmp = if (fromDisk != null) {
                        Diag.iconDiskHits.incrementAndGet()
                        if (!colors.contains(fileName)) {
                            // Cache antigo sem cor: lê uma versão pequena só para calcular.
                            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 })
                                ?.let { newColors[fileName] = IconRenderer.dominantColor(it); it.recycle() }
                        }
                        fromDisk
                    } else {
                        Diag.iconRenders.incrementAndGet()
                        val t0 = android.os.SystemClock.elapsedRealtime()
                        val plain = IconRenderer.render(ri.loadIcon(pm), iconPx, shape)
                        newColors[fileName] = IconRenderer.dominantColor(plain)
                        val sw = if (shadow) IconRenderer.addShadow(plain).also { plain.recycle() } else plain
                        runCatching { writePng(file, sw) }
                            .onFailure { Diag.error("Ícones", "falha ao salvar $key", it) }
                        val dt = android.os.SystemClock.elapsedRealtime() - t0
                        if (dt >= 20) Diag.slowIcons[info.packageName] = dt
                        sw.copy(Bitmap.Config.HARDWARE, false)?.also { sw.recycle() } ?: sw
                    }
                    bitmapCache[cacheKey] = bmp
                    bmp
                }
                val original = labelCache.getOrPut("$key|$stamp") { ri.loadLabel(pm).toString().trim() }
                val auto = Categorizer.categorize(ai, original)
                val legacy = when {
                    key in forcedGames -> Category.GAMES
                    key in forcedApps && (auto == Category.GAMES || auto == Category.EMULATORS) -> Category.OTHER
                    else -> null
                }
                if (legacy != null) migrated[key] = legacy
                AppEntry(
                    originalLabel = original,
                    label = prefs.customLabel(component) ?: original,
                    component = component,
                    icon = icon,
                    pinned = key in pinned,
                    autoCategory = auto,
                    category = prefs.categoryOverride(component) ?: legacy ?: auto,
                    color = newColors[fileName] ?: colors.getInt(fileName, android.graphics.Color.GRAY),
                    haloSource = HaloSource(glowKey, ri, iconPx, shape),
                )
            }
        }
        val result = pool.invokeAll(tasks).mapNotNull { f ->
            runCatching { f.get() }.onFailure { Diag.error("Apps", "falha ao carregar um app", it.cause ?: it) }.getOrNull()
        }

        if (forcedGames.isNotEmpty() || forcedApps.isNotEmpty()) prefs.finishLegacyMigration(migrated)

        // Mantém variantes recentes, mas prefere as usadas na grade atual na hora de podar.
        trimDisk(dir, usedFiles)
        colors.edit().apply {
            colors.all.keys.filter { !File(dir, it).isFile }.forEach(::remove)
            newColors.forEach { (k, v) -> if (File(dir, k).isFile) putInt(k, v) }
        }.apply()
        return result
    }

    private val hwOptions = ThreadLocal.withInitial {
        BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
    }

    private fun writePng(file: File, bitmap: Bitmap) {
        val tmp = File.createTempFile(".icon-", ".tmp", file.parentFile)
        try {
            if (tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) })
                check(tmp.renameTo(file)) { "Não foi possível mover o ícone para o cache" }
        } finally {
            tmp.delete()
        }
    }

    private fun trimDisk(dir: File, active: Set<String>) {
        val entries = dir.listFiles()?.filter { it.extension == "png" } ?: return
        val sizes = entries.associateWith { it.length() }
        var used = sizes.values.sum()
        if (used <= DISK_LIMIT) return
        for (file in entries.sortedWith(compareBy<File> { it.name in active }.thenBy { it.lastModified() })) {
            if (used <= DISK_LIMIT) break
            if (file.delete()) used -= sizes.getValue(file)
        }
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Apps de uma aba: sem ocultos, fixados primeiro, resto pela ordenação escolhida. */
    fun visible(all: List<AppEntry>, prefs: Prefs, tab: String): List<AppEntry> {
        val hidden = prefs.hidden
        val pinOrder = prefs.pinned
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        val shown = all.filter { it.component.flattenToString() !in hidden && inTab(it, tab) }
        val pinned = shown.filter { it.pinned }.sortedBy { pinOrder.indexOf(it.component.flattenToString()) }
        val alpha = Comparator<AppEntry> { a, b -> collator.compare(a.label, b.label) }
        val sort = prefs.sort
        val (counts, last) = if (sort == Prefs.Sort.ALPHA) emptyMap<String, Int>() to emptyMap() else prefs.usageSnapshot()
        val rest = shown.filter { !it.pinned }.sortedWith(
            when (sort) {
                Prefs.Sort.ALPHA -> alpha
                Prefs.Sort.MOST_USED -> compareByDescending<AppEntry> { counts[it.component.flattenToString()] ?: 0 }.then(alpha)
                Prefs.Sort.RECENT -> compareByDescending<AppEntry> { last[it.component.flattenToString()] ?: 0L }.then(alpha)
            }
        )
        return pinned + rest
    }

    /** Quantos apps (não ocultos) em cada aba, numa passada só. */
    fun counts(all: List<AppEntry>, hidden: Set<String>): Map<String, Int> {
        val m = HashMap<String, Int>()
        for (a in all) {
            if (a.component.flattenToString() in hidden) continue
            m[Prefs.TAB_ALL] = (m[Prefs.TAB_ALL] ?: 0) + 1
            if (a.pinned) m[Prefs.TAB_FAV] = (m[Prefs.TAB_FAV] ?: 0) + 1
            m[a.category.name] = (m[a.category.name] ?: 0) + 1
        }
        return m
    }

    private fun inTab(app: AppEntry, tab: String) = when (tab) {
        Prefs.TAB_ALL -> true
        Prefs.TAB_FAV -> app.pinned
        else -> app.category.name == tab
    }

    /** Últimos apps abertos (para a fileira Continuar), sem ocultos. */
    fun recent(all: List<AppEntry>, prefs: Prefs, max: Int): List<AppEntry> {
        val hidden = prefs.hidden
        val (_, last) = prefs.usageSnapshot()
        return all.filter { it.component.flattenToString() !in hidden && (last[it.component.flattenToString()] ?: 0L) > 0 }
            .sortedByDescending { last[it.component.flattenToString()] }
            .take(max)
    }

    fun sortedByName(all: List<AppEntry>): List<AppEntry> {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return all.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }
}

class AppAdapter(context: Context) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val density = context.resources.displayMetrics.density
    /** Densidade do texto (com a escala de fonte do sistema): define a altura reservada ao nome. */
    var textDensity = density * context.resources.configuration.fontScale
    private var items: List<AppEntry> = emptyList()

    var iconPx = (64 * density).toInt()
    /** Tamanho em que os bitmaps foram desenhados; com sombra a imagem é maior que o ícone. */
    var renderPx = 0
    var textSizeSp = 13f
    var labelMode = Prefs.LabelMode.ALWAYS
    /** O ícone selecionado aumenta um pouco. */
    var selectZoom = true
    var useIconGlow = false
    var shadow = false
    var accent = 0
    var animations = true
    var selected = -1
    /** A grade está com o foco? Sem foco (ex.: na fileira Continuar) nada fica destacado nela. */
    var highlightActive = true
    /** Antes da primeira carga mostra formas cinza no lugar dos ícones. */
    var placeholders = 0

    /**
     * Nomes com o texto "pré-calculado" (formato das letras já medido). Ao girar a tela a grade
     * remede todos os nomes; com isto o Android só ajusta a largura, sem medir as letras de novo.
     */
    var textParams: android.text.PrecomputedText.Params? = null
        set(v) { if (field != v) { field = v; precomputed.clear() } }
    private val precomputed = ConcurrentHashMap<String, android.text.PrecomputedText>()

    /** Pré-calcula os nomes em segundo plano (chamado após carregar a lista). */
    fun warmLabels(labels: Collection<String>) {
        val p = textParams ?: return
        for (l in labels) if (!precomputed.containsKey(l)) {
            runCatching { precomputed[l] = android.text.PrecomputedText.create(l, p) }
        }
    }

    private fun labelText(label: String): CharSequence {
        val p = textParams ?: return label
        return precomputed[label] ?: runCatching { android.text.PrecomputedText.create(label, p) }
            .getOrNull()?.also { precomputed[label] = it } ?: label
    }

    /** Lê os parâmetros de texto de um nome "modelo", com o tamanho atual. */
    fun refreshTextParams() {
        val proto = inflater.inflate(R.layout.item_app, android.widget.FrameLayout(inflater.context), false).findViewById<TextView>(R.id.label)
        proto.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        textParams = proto.textMetricsParams
    }

    fun submit(list: List<AppEntry>, force: Boolean = false): Boolean {
        if (!force && items == list) return false
        items = list
        notifyDataSetChanged()
        return true
    }

    fun itemOrNull(pos: Int): AppEntry? = items.getOrNull(pos)
    fun indexOf(component: ComponentName?) = items.indexOfFirst { it.component == component }

    override fun getCount() = if (items.isEmpty()) placeholders else items.size
    override fun getItem(pos: Int): Any? = items.getOrNull(pos)
    override fun getItemId(pos: Int) = items.getOrNull(pos)?.component?.hashCode()?.toLong() ?: -pos.toLong() - 1
    override fun isEnabled(position: Int) = items.isNotEmpty()
    override fun areAllItemsEnabled() = items.isNotEmpty()
    override fun hasStableIds() = true

    private class Holder(view: View) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val label: TextView = view.findViewById(R.id.label)
        val pin: View = view.findViewById(R.id.pin)
        /** Moldura do ícone: é ela que cresce na seleção (o nome fica do mesmo tamanho). */
        val iconBox: View = icon.parent as View
        var boundIconPx = -1
        var boundViewPx = -1
        var boundTextSp = -1f
        var boundShadow: Boolean? = null
        var boundIcon: Bitmap? = null
        val halo = FocusHalo(iconBox as FrameLayout, icon)
        var boundLabel: String? = null
    }

    /**
     * Geometria fixa da célula (ver [LayoutMath]): altura, recuos, espaço do ícone e do nome só
     * dependem do tamanho do ícone. [viewPx] é o tamanho da imagem (com sombra ela é 1,2× o
     * ícone e preenche o espaço do ícone; sem sombra, fica no centro dele).
     */
    private fun applyGeometry(view: View, h: Holder, viewPx: Int) {
        val slot = LayoutMath.slotPx(iconPx)
        val lp = view.layoutParams as AbsListView.LayoutParams
        val cellH = LayoutMath.cellHeight(iconPx, density, textDensity)
        if (lp.height != cellH) { lp.height = cellH; view.layoutParams = lp }
        val side = (LayoutMath.PAD_SIDE_DP * density).toInt()
        view.setPadding(side, (LayoutMath.PAD_TOP_DP * density).toInt(), side, (LayoutMath.PAD_BOTTOM_DP * density).toInt())
        h.iconBox.layoutParams = (h.iconBox.layoutParams as LinearLayout.LayoutParams).apply { width = slot; height = slot }
        h.icon.layoutParams = (h.icon.layoutParams as FrameLayout.LayoutParams).apply {
            width = viewPx; height = viewPx; gravity = Gravity.CENTER; setMargins(0, 0, 0, 0)
        }
        // Alfinete no canto do ícone (não do espaço em volta), em qualquer tamanho.
        val inset = (slot - iconPx) / 2 - (6 * density).toInt()
        h.pin.layoutParams = (h.pin.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = inset; marginEnd = inset
        }
        h.label.layoutParams = (h.label.layoutParams as LinearLayout.LayoutParams).apply {
            height = LayoutMath.labelPx(textDensity); topMargin = (LayoutMath.GAP_DP * density).toInt()
        }
        h.boundIconPx = iconPx
        h.boundViewPx = viewPx
    }

    override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.item_app, parent, false).also {
            it.tag = Holder(it)
            it.layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val h = view.tag as Holder
        val app = items.getOrNull(pos)
        if (app == null) {
            // Placeholder de carregamento.
            if (h.boundIconPx != iconPx || h.boundViewPx != iconPx) applyGeometry(view, h, iconPx)
            h.icon.setImageResource(R.drawable.placeholder_icon)
            h.boundIcon = null
            h.halo.show(null)
            h.label.text = ""
            h.boundLabel = null
            h.label.visibility = labelVisibility(false)
            h.pin.visibility = View.GONE
            return view
        }

        // Só mexe no layout quando o tamanho do ícone mudou (evita relayout a cada rolagem).
        val ratio = if (renderPx > 0) app.icon.width.toFloat() / renderPx else 1f
        val viewPx = (iconPx * ratio).toInt()
        if (h.boundIconPx != iconPx || h.boundViewPx != viewPx) applyGeometry(view, h, viewPx)
        if (h.boundTextSp != textSizeSp) {
            h.label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            h.boundTextSp = textSizeSp
            h.boundLabel = null // refaz o nome com o tamanho novo
        }
        if (h.boundShadow != shadow) {
            // Sombra no texto só com papel de parede (desenhar sombra custa).
            if (shadow) h.label.setShadowLayer(4f * density, 0f, density, 0xCC000000.toInt())
            else h.label.setShadowLayer(0f, 0f, 0f, 0)
            h.boundShadow = shadow
        }
        // Ao girar, a grade reaproveita os mesmos quadros: só troca ícone/nome se mudou.
        // (refazer o texto de cada nome era a parte cara do relayout.)
        if (h.boundIcon !== app.icon) { h.icon.setImageBitmap(app.icon); h.boundIcon = app.icon }
        h.label.visibility = labelVisibility(pos == selected && highlightActive)
        if (h.boundLabel != app.label) {
            try {
                h.label.text = labelText(app.label)
            } catch (e: IllegalArgumentException) {
                // Parâmetros do texto não batem (ex.: tamanho mudou): usa texto comum.
                textParams = null
                h.label.text = app.label
            }
            h.boundLabel = app.label
            view.contentDescription = app.label
        }
        h.pin.visibility = if (app.pinned) View.VISIBLE else View.GONE

        // Nome do selecionado em branco puro; os outros um pouco mais suaves (cor não muda o texto pré-calculado).
        val on = pos == selected && highlightActive
        updateIconGlow(view, pos, on)
        h.label.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xD9FFFFFF.toInt())
        // Só o ícone cresce: antes a célula inteira crescia e o nome passava da borda do cartão.
        val scale = if (selectZoom && on) SELECTED_SCALE else 1f
        if (view.scaleX != 1f) { view.animate().cancel(); view.scaleX = 1f; view.scaleY = 1f }
        if (h.iconBox.scaleX != scale) {
            h.iconBox.animate().cancel()
            h.iconBox.scaleX = scale
            h.iconBox.scaleY = scale
        }
        return view
    }

    internal fun updateIconGlow(view: View, pos: Int, on: Boolean) {
        val holder = view.tag as? Holder ?: return
        holder.halo.show(if (on && useIconGlow) items.getOrNull(pos)?.haloSource else null)
    }

    /**
     * Nunca: o nome sai e o ícone fica no centro. Só no selecionado: nos outros o nome fica
     * invisível mas o espaço continua reservado (nada se mexe ao andar pela grade).
     */
    fun labelVisibility(selected: Boolean) = when (labelMode) {
        Prefs.LabelMode.ALWAYS -> View.VISIBLE
        Prefs.LabelMode.SELECTED -> if (selected) View.VISIBLE else View.INVISIBLE
        Prefs.LabelMode.NEVER -> View.GONE
    }

    companion object {
        const val SELECTED_SCALE = 1.08f
    }
}
