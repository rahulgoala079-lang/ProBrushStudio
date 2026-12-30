package com.probrush.studio

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView

/**
 * Adapter for the Brush Library popover: one row per [BrushPreset] of the selected
 * category, with a live rendered curved stroke preview and the brush name.
 */
class BrushAdapter(private val context: Context) : BaseAdapter() {

    private var items: List<BrushPreset> = BrushPresets.byCategory(BrushPresets.SKETCHING)
    private var activeId: String = BrushPresets.DEFAULT.id
    private var currentCategory: String = BrushPresets.SKETCHING
    private var customBrushes: List<BrushPreset> = emptyList()
    private var query: String = ""
    private var recentIds: List<String> = emptyList()
    private var pinnedIds: Set<String> = emptySet()

    /** Long-press on a brush row toggles its pin. */
    var onPinToggle: ((BrushPreset) -> Unit)? = null

    /** Live search across every category. */
    fun setQuery(q: String) {
        query = q.trim()
        refresh()
    }

    /** Recently used + pinned brush ids shown in the Recent category. */
    fun setRecent(recent: List<String>, pinned: Set<String>) {
        recentIds = recent
        pinnedIds = pinned
        refresh()
    }

    /** Filters the list to one of the Procreate categories, Recent or Custom. */
    fun setCategory(category: String) {
        currentCategory = category
        refresh()
    }

    private fun refresh() {
        items = when {
            query.isNotEmpty() -> {
                val q = query.lowercase()
                BrushPresets.ALL.filter {
                    it.name.lowercase().contains(q) || it.category.lowercase().contains(q)
                }
            }
            currentCategory == BrushPresets.RECENT -> {
                val map = BrushPresets.ALL.associateBy { it.id }
                val ordered = pinnedIds.toList() + recentIds
                ordered.mapNotNull { map[it] }.distinctBy { it.id }
            }
            currentCategory == BrushPresets.CUSTOM -> customBrushes
            else -> BrushPresets.byCategory(currentCategory)
        }
        notifyDataSetChanged()
    }

    /** Replaces the Imported / Custom list (after a new brush is saved). */
    fun setCustomBrushes(list: List<BrushPreset>) {
        customBrushes = list
        if (currentCategory == BrushPresets.CUSTOM) {
            items = list
            notifyDataSetChanged()
        }
    }
    private val inflater = LayoutInflater.from(context)

    var onPresetClick: ((BrushPreset) -> Unit)? = null

    fun setActive(id: String) {
        if (id == activeId) return
        activeId = id
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): BrushPreset = items[position]

    override fun getItemId(position: Int): Long = items[position].id.hashCode().toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: inflater.inflate(R.layout.item_brush, parent, false)
        val preset = items[position]

        val preview = view.findViewById<BrushStrokePreview>(R.id.brushPreview)
        val name = view.findViewById<TextView>(R.id.brushName)
        val category = view.findViewById<TextView>(R.id.brushCategory)

        preview.preset = preset
        name.text = preset.name
        category.text = preset.category
        view.isActivated = preset.id == activeId

        val pin = view.findViewById<TextView>(R.id.brushPin)
        if (pin != null) {
            val pinned = pinnedIds.contains(preset.id)
            pin.alpha = if (pinned) 1f else 0.25f
            pin.setTextColor(if (pinned) 0xFF0A84FF.toInt() else 0xFF8E8E93.toInt())
        }

        view.setOnClickListener { onPresetClick?.invoke(preset) }
        view.setOnLongClickListener {
            onPinToggle?.invoke(preset)
            true
        }
        return view
    }
}
