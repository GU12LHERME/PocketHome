package com.pockethome

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageView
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
    /** Detecção automática (categoria do Android ou emulador conhecido). */
    val autoGame: Boolean,
    /** Resultado final, já com a correção manual do usuário. */
    val game: Boolean,
)

object AppRepository {
    /*
     * Desempenho: os ícones do Android (adaptativos) são caros de desenhar a cada quadro,
     * principalmente com dezenas na tela. Aqui cada ícone é desenhado UMA vez num bitmap do
     * tamanho exato e guardado em memória e em disco (cache/icons). Nas próximas aberturas
     * o launcher só lê os PNGs prontos, sem consultar o ícone de cada app.
     */
    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()
    private val labelCache = ConcurrentHashMap<String, String>()

    /** Ícones são lidos/desenhados em paralelo (até 4 de cada vez). */
    private val pool = Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
    ) { r -> Thread(r, "icones").apply { priority = Thread.NORM_PRIORITY - 1 } }

    /** Trechos de nome de pacote de emuladores e frontends comuns. */
    private val GAME_HINTS = listOf(
        "retroarch", "dolphin", "ppsspp", "aethersx2", "nethersx2", "duckstation", "yuzu", "sudachi",
        "citron", "eden", "torzu", "skyline", "strato", "citra", "lime3ds", "azahar", "mupen64", "melonds",
        "drastic", "redream", "flycast", "vita3k", "winlator", "gamehub", "daijishou", "es_de", "mgba",
        "lemuroid", "pizzaboy", "snes9x", "mame", "scummvm", "ryujinx", "cemu", "xemu", "emulator",
        "emu.", ".emu", "playstation", "nintendo", "steamlink", "moonlight", "xcloud", "geforcenow",
    )

    fun invalidate(packageName: String?) {
        if (packageName == null) {
            bitmapCache.clear(); labelCache.clear(); return
        }
        bitmapCache.keys.removeAll { it.startsWith("$packageName/") }
        labelCache.keys.removeAll { it.startsWith("$packageName/") }
    }

    /** Limpa o cache de ícones da memória e do disco (ferramenta de diagnóstico). */
    fun clearAll(context: Context) {
        invalidate(null)
        File(context.cacheDir, "icons").deleteRecursively()
    }

    /** Todos os apps abríveis (inclui ocultos), sem o próprio launcher. Roda fora da thread principal. */
    fun queryAll(context: Context, prefs: Prefs, iconPx: Int): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pinned = prefs.pinned.toSet()
        val forcedGames = prefs.forcedGames
        val forcedApps = prefs.forcedApps
        val dir = File(context.cacheDir, "icons").apply { mkdirs() }
        val usedFiles = HashSet<String>()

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
                val cacheKey = "$key|$stamp|$iconPx"
                val fileName = sha1(cacheKey) + ".png"
                synchronized(usedFiles) { usedFiles += fileName }

                val icon = bitmapCache[cacheKey]?.also { Diag.iconMemHits.incrementAndGet() } ?: run {
                    val file = File(dir, fileName)
                    val fromDisk = if (file.exists()) BitmapFactory.decodeFile(file.path) else null
                    val bmp = if (fromDisk != null) {
                        Diag.iconDiskHits.incrementAndGet(); fromDisk
                    } else {
                        Diag.iconRenders.incrementAndGet()
                        render(ri.loadIcon(pm), iconPx).also { b ->
                            runCatching { file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                                .onFailure { Diag.error("Ícones", "falha ao salvar $key", it) }
                        }
                    }
                    bitmapCache.keys.removeAll { it.startsWith("$key|") }
                    bitmapCache[cacheKey] = bmp
                    bmp
                }
                val original = labelCache.getOrPut("$key|$stamp") { ri.loadLabel(pm).toString().trim() }
                val autoGame = isGameAuto(ai)
                AppEntry(
                    originalLabel = original,
                    label = prefs.customLabel(component) ?: original,
                    component = component,
                    icon = icon,
                    pinned = key in pinned,
                    autoGame = autoGame,
                    game = key in forcedGames || (autoGame && key !in forcedApps),
                )
            }
        }
        val result = pool.invokeAll(tasks).mapNotNull { f ->
            runCatching { f.get() }.onFailure { Diag.error("Apps", "falha ao carregar um app", it.cause ?: it) }.getOrNull()
        }

        // Apaga do disco ícones de apps removidos ou de tamanhos antigos.
        dir.listFiles()?.forEach { if (it.name !in usedFiles) it.delete() }
        return result
    }

    private fun isGameAuto(ai: ApplicationInfo): Boolean {
        if (ai.category == ApplicationInfo.CATEGORY_GAME) return true
        @Suppress("DEPRECATION")
        if (ai.flags and ApplicationInfo.FLAG_IS_GAME != 0) return true
        val pkg = ai.packageName.lowercase()
        return GAME_HINTS.any { it in pkg }
    }

    private fun render(d: android.graphics.drawable.Drawable, px: Int): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, px, px)
        d.draw(Canvas(bmp))
        return bmp
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Apps de uma aba: sem ocultos, fixados primeiro, resto pela ordenação escolhida. */
    fun visible(all: List<AppEntry>, prefs: Prefs, tab: Prefs.Tab): List<AppEntry> {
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

    fun count(all: List<AppEntry>, hidden: Set<String>, tab: Prefs.Tab) =
        all.count { it.component.flattenToString() !in hidden && inTab(it, tab) }

    private fun inTab(app: AppEntry, tab: Prefs.Tab) = when (tab) {
        Prefs.Tab.ALL -> true
        Prefs.Tab.GAMES -> app.game
        Prefs.Tab.APPS -> !app.game
        Prefs.Tab.FAVORITES -> app.pinned
    }

    fun sortedByName(all: List<AppEntry>): List<AppEntry> {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return all.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }
}

class AppAdapter(context: Context) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val density = context.resources.displayMetrics.density
    private var items: List<AppEntry> = emptyList()

    var iconPx = (64 * density).toInt()
    var textSizeSp = 13f
    var showLabels = true
    var shadow = false
    var accent = 0
    var animations = true
    var selected = -1

    fun submit(list: List<AppEntry>) {
        items = list
        notifyDataSetChanged()
    }

    fun itemOrNull(pos: Int): AppEntry? = items.getOrNull(pos)
    fun indexOf(component: ComponentName?) = items.indexOfFirst { it.component == component }

    override fun getCount() = items.size
    override fun getItem(pos: Int) = items[pos]
    override fun getItemId(pos: Int) = items[pos].component.hashCode().toLong()
    override fun hasStableIds() = true

    private class Holder(view: View) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val label: TextView = view.findViewById(R.id.label)
        val pin: View = view.findViewById(R.id.pin)
        var boundIconPx = -1
        var boundTextSp = -1f
        var boundShadow: Boolean? = null
        var boundIcon: Bitmap? = null
        var boundLabel: String? = null
    }

    override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.item_app, parent, false).also {
            it.tag = Holder(it)
            it.layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val h = view.tag as Holder
        val app = items[pos]

        // Só mexe no layout quando algo realmente mudou (evita relayout a cada rolagem).
        if (h.boundIconPx != iconPx) {
            h.icon.layoutParams = h.icon.layoutParams.apply { width = iconPx; height = iconPx }
            h.boundIconPx = iconPx
        }
        if (h.boundTextSp != textSizeSp) {
            h.label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            h.boundTextSp = textSizeSp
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
        h.label.visibility = if (showLabels) View.VISIBLE else View.GONE
        if (h.boundLabel != app.label) { h.label.text = app.label; h.boundLabel = app.label; view.contentDescription = app.label }
        h.pin.visibility = if (app.pinned) View.VISIBLE else View.GONE
        if (app.pinned) h.pin.background.mutate().setTint(accent)

        val scale = if (animations && pos == selected) SELECTED_SCALE else 1f
        if (view.scaleX != scale) {
            view.animate().cancel()
            view.scaleX = scale
            view.scaleY = scale
        }
        return view
    }

    companion object {
        const val SELECTED_SCALE = 1.08f
    }
}
