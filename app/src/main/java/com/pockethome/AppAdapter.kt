package com.pockethome

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap

/** Um app instalado. [originalLabel] é o nome do sistema; [label] pode ser o nome personalizado. */
data class AppEntry(
    val originalLabel: String,
    val label: String,
    val component: ComponentName,
    val icon: Drawable,
    val pinned: Boolean,
)

object AppRepository {
    // Cache de ícones e nomes: carregar ícone é a parte lenta, então só recarrega o que mudou.
    private val iconCache = ConcurrentHashMap<String, Drawable>()
    private val labelCache = ConcurrentHashMap<String, String>()

    fun invalidate(packageName: String?) {
        if (packageName == null) {
            iconCache.clear(); labelCache.clear(); return
        }
        iconCache.keys.removeAll { it.startsWith("$packageName/") }
        labelCache.keys.removeAll { it.startsWith("$packageName/") }
    }

    /** Todos os apps abríveis (inclui ocultos), sem o próprio launcher. */
    fun queryAll(context: Context, prefs: Prefs): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val pinned = prefs.pinned.toSet()
        return pm.queryIntentActivities(intent, 0)
            .asSequence()
            .filter { it.activityInfo.packageName != context.packageName }
            .map { ri ->
                val info = ri.activityInfo
                val component = ComponentName(info.packageName, info.name)
                val key = component.flattenToString()
                val original = labelCache.getOrPut(key) { ri.loadLabel(pm).toString().trim() }
                AppEntry(
                    originalLabel = original,
                    label = prefs.customLabel(component) ?: original,
                    component = component,
                    icon = iconCache.getOrPut(key) { ri.loadIcon(pm) },
                    pinned = key in pinned,
                )
            }
            .distinctBy { it.component }
            .toList()
    }

    /** Lista para a grade: sem ocultos, fixados primeiro (na ordem em que foram fixados), resto pela ordenação escolhida. */
    fun visible(all: List<AppEntry>, prefs: Prefs): List<AppEntry> {
        val hidden = prefs.hidden
        val pinOrder = prefs.pinned
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        val shown = all.filter { it.component.flattenToString() !in hidden }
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

    fun sortedByName(all: List<AppEntry>): List<AppEntry> {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return all.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }
}

class AppAdapter(context: Context) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val density = context.resources.displayMetrics.density
    private var items: List<AppEntry> = emptyList()

    var iconSizeDp = 64
    var showLabels = true
    var accent = 0
    var animations = true
    var selected = -1

    val cellWidthPx: Int get() = ((iconSizeDp + 52) * density).toInt()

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
    }

    override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.item_app, parent, false).also { it.tag = Holder(it) }
        val h = view.tag as Holder
        val app = items[pos]
        val sizePx = (iconSizeDp * density).toInt()

        val lp = view.layoutParams as? AbsListView.LayoutParams
        if (lp == null || lp.width != cellWidthPx) {
            view.layoutParams = AbsListView.LayoutParams(cellWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        if (h.icon.layoutParams.width != sizePx) {
            h.icon.layoutParams = h.icon.layoutParams.apply { width = sizePx; height = sizePx }
        }
        h.icon.setImageDrawable(app.icon)
        h.label.visibility = if (showLabels) View.VISIBLE else View.GONE
        h.label.text = app.label
        h.pin.visibility = if (app.pinned) View.VISIBLE else View.GONE
        if (app.pinned) h.pin.background.mutate().setTint(accent)

        val scale = if (animations && pos == selected) SELECTED_SCALE else 1f
        view.animate().cancel()
        view.scaleX = scale
        view.scaleY = scale
        view.contentDescription = app.label
        return view
    }

    companion object {
        const val SELECTED_SCALE = 1.08f
    }
}
