package com.pockethome

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import java.text.Collator

data class AppEntry(val label: String, val component: ComponentName, val icon: Drawable)

object AppRepository {
    /** Lista todos os apps abríveis, em ordem alfabética, sem o próprio launcher. */
    fun query(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return pm.queryIntentActivities(intent, 0)
            .asSequence()
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                val info = it.activityInfo
                AppEntry(
                    label = it.loadLabel(pm).toString().trim(),
                    component = ComponentName(info.packageName, info.name),
                    icon = it.loadIcon(pm),
                )
            }
            .distinctBy { it.component }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
            .toList()
    }
}

class AppAdapter(context: Context) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private var items: List<AppEntry> = emptyList()

    fun submit(list: List<AppEntry>) {
        items = list
        notifyDataSetChanged()
    }

    fun itemOrNull(pos: Int): AppEntry? = items.getOrNull(pos)

    override fun getCount() = items.size
    override fun getItem(pos: Int) = items[pos]
    override fun getItemId(pos: Int) = items[pos].component.hashCode().toLong()
    override fun hasStableIds() = true

    override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.item_app, parent, false)
        val app = items[pos]
        view.findViewById<ImageView>(R.id.icon).setImageDrawable(app.icon)
        view.findViewById<TextView>(R.id.label).text = app.label
        return view
    }
}
