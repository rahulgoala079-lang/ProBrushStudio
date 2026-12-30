package com.probrush.studio

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView

/**
 * Adapter for the Brush Library popover: one row per [BrushPreset] with a live
 * rendered curved stroke preview, the brush name and its category tag.
 */
class BrushAdapter(private val context: Context) : BaseAdapter() {

    private var items: List<BrushPreset> = BrushPresets.ALL
    private var activeId: String = items[0].id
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
