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

    /** Filters the list to one of the six Procreate categories or Imported / Custom. */
    fun setCategory(category: String) {
        currentCategory = category
        items = if (category == BrushPresets.CUSTOM) customBrushes
        else BrushPresets.byCategory(category)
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

        view.setOnClickListener { onPresetClick?.invoke(preset) }
        return view
    }
}
