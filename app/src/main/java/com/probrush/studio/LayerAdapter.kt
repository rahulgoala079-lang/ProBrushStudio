package com.probrush.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView

/**
 * Adapter for the layers drawer list. Each row shows the live thumbnail, the layer
 * name, a short info line (blend mode · opacity · tags) and the visibility checkbox.
 */
class LayerAdapter(private val context: Context) : BaseAdapter() {

    private var allItems: List<LayerInfo> = emptyList()
    private var items: List<LayerInfo> = emptyList()
    private val thumbs = HashMap<Int, Bitmap>()
    private val collapsedGroups = HashSet<Int>()
    private val inflater = LayoutInflater.from(context)

    /** Group header tapped: collapse / expand the folder. */
    var onGroupToggle: ((Int) -> Unit)? = null

    /** Group header long-pressed: toggle the folder's visibility. */
    var onGroupVisibility: ((Int, Boolean) -> Unit)? = null

    /** Row tapped (selects the layer and opens its quick options). */
    var onRowClick: ((LayerInfo) -> Unit)? = null

    /** Visibility checkbox toggled. */
    var onVisibilityChanged: ((LayerInfo, Boolean) -> Unit)? = null

    fun submit(list: List<LayerInfo>) {
        allItems = list
        rebuildVisible()
    }

    /** Hides the members of collapsed groups (the folder header row stays visible). */
    private fun rebuildVisible() {
        val out = ArrayList<LayerInfo>(allItems.size)
        var lastGroup = -1
        for (info in allItems) {
            val g = info.groupId
            if (g != 0) {
                val firstOfGroup = g != lastGroup
                lastGroup = g
                if (!firstOfGroup && collapsedGroups.contains(g)) continue
            } else {
                lastGroup = -1
            }
            out.add(info)
        }
        items = out
        notifyDataSetChanged()
    }

    fun toggleGroup(groupId: Int) {
        if (groupId == 0) return
        if (!collapsedGroups.add(groupId)) collapsedGroups.remove(groupId)
        rebuildVisible()
    }

    fun setThumbnail(layerId: Int, bitmap: Bitmap) {
        thumbs[layerId] = bitmap
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): LayerInfo = items[position]

    override fun getItemId(position: Int): Long = items[position].id.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: inflater.inflate(R.layout.item_layer, parent, false)
        val info = items[position]

        val thumb = view.findViewById<ImageView>(R.id.layerThumb)
        val name = view.findViewById<TextView>(R.id.layerName)
        val infoText = view.findViewById<TextView>(R.id.layerInfo)
        val check = view.findViewById<CheckBox>(R.id.layerVisible)
        val header = view.findViewById<TextView>(R.id.layerGroupHeader)

        // Folder header: shown on the first row of a group.
        val groupId = info.groupId
        val firstOfGroup = groupId != 0 && (position == 0 || items[position - 1].groupId != groupId)
        if (firstOfGroup) {
            header.visibility = View.VISIBLE
            val arrow = if (collapsedGroups.contains(groupId)) "\u25B8" else "\u25BE"
            header.text = arrow + "  Group " + groupId + (if (!info.isVisible) "  (hidden)" else "")
            header.setOnClickListener {
                toggleGroup(groupId)
                onGroupToggle?.invoke(groupId)
            }
            header.setOnLongClickListener {
                onGroupVisibility?.invoke(groupId, !info.isVisible)
                true
            }
        } else {
            header.visibility = View.GONE
            header.setOnClickListener(null)
            header.setOnLongClickListener(null)
        }

        view.isActivated = info.isActive
        name.text = info.name

        if (info.isBackground) {
            thumb.setImageDrawable(ColorDrawable(info.color))
        } else {
            val bitmap = thumbs[info.id]
            if (bitmap != null) thumb.setImageBitmap(bitmap) else thumb.setImageDrawable(null)
        }

        val details = StringBuilder()
        if (info.isBackground) {
            details.append(context.getString(R.string.layer_background))
        } else {
            details.append(info.blendMode.label)
            details.append(" · ")
            details.append((info.opacity * 100f).toInt())
            details.append('%')
        }
        if (!info.isVisible) details.append(" · ").append(context.getString(R.string.layer_hidden))
        if (info.alphaLock) details.append(" · ").append(context.getString(R.string.layer_locked_tag))
        if (info.isClipped) details.append(" · ").append(context.getString(R.string.layer_clipped_tag))
        infoText.text = details.toString()

        check.setOnCheckedChangeListener(null)
        check.isChecked = info.isVisible
        check.setOnCheckedChangeListener { _, isChecked ->
            onVisibilityChanged?.invoke(info, isChecked)
        }

        view.setOnClickListener { onRowClick?.invoke(info) }
        return view
    }
}
