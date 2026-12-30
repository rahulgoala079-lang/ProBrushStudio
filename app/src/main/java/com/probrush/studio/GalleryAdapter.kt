package com.probrush.studio

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Gallery grid adapter: crisp elevated artwork cards with the thumbnail composited over
 * white, tactile press scale (0.96 on touch down, spring bounce back to 1.0 on release),
 * a ••• More button and muted metadata.
 */
class GalleryAdapter(
    private val activity: Activity,
    private val storage: ProjectStorageManager
) : BaseAdapter() {

    var onOpen: ((ProjectStorageManager.ProjectInfo) -> Unit)? = null
    var onMore: ((ProjectStorageManager.ProjectInfo, View) -> Unit)? = null

    private var items: List<ProjectStorageManager.ProjectInfo> = emptyList()
    private val thumbs = HashMap<String, Bitmap?>()
    private val dateFormat = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
    private val inflater = LayoutInflater.from(activity)

    fun submit(list: List<ProjectStorageManager.ProjectInfo>) {
        items = list
        thumbs.clear()          // thumbnails may have just been re-saved
        notifyDataSetChanged()
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): ProjectStorageManager.ProjectInfo? = items[position]
    override fun getItemId(position: Int): Long = items[position].id.hashCode().toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: inflater.inflate(R.layout.item_gallery_artwork, parent, false)
        val info = items[position]
        val thumb = view.findViewById<ImageView>(R.id.artworkThumb)
        val title = view.findViewById<TextView>(R.id.artworkTitle)
        val meta = view.findViewById<TextView>(R.id.artworkMeta)
        val more = view.findViewById<TextView>(R.id.artworkMore)

        val bmp = thumbs.getOrPut(info.id) {
            val raw = BitmapFactory.decodeFile(storage.thumbFile(info.id).absolutePath)
            if (raw != null) compositeOverWhite(raw) else null
        }
        if (bmp != null) thumb.setImageBitmap(bmp) else thumb.setImageDrawable(null)
        title.text = info.name
        meta.text = info.width.toString() + " × " + info.height + " px · " +
            dateFormat.format(Date(info.modified))

        more.setOnClickListener { onMore?.invoke(info, more) }
        attachPressScale(view)
        return view
    }

    /** Draws the thumbnail over a crisp white canvas so it never looks dull grey. */
    private fun compositeOverWhite(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, Rect(0, 0, source.width, source.height),
            Rect(0, 0, out.width, out.height), paint)
        return out
    }

    /** 0.96 press scale with a spring bounce back to 1.0 and a haptic tick. */
    private fun attachPressScale(view: View) {
        val springX = SpringAnimation(view, SpringAnimation.SCALE_X, 1f).apply {
            setSpring(
                SpringForce()
                    .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                    .setDampingRatio(SpringForce.DAMPING_RATIO_LOW_BOUNCY)
            )
            setMinimumVisibleChange(0.001f)
        }
        val springY = SpringAnimation(view, SpringAnimation.SCALE_Y, 1f).apply {
            setSpring(
                SpringForce()
                    .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                    .setDampingRatio(SpringForce.DAMPING_RATIO_LOW_BOUNCY)
            )
            setMinimumVisibleChange(0.001f)
        }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    try {
                        v.animate().cancel()
                        v.scaleX = 0.96f
                        v.scaleY = 0.96f
                    } catch (e: Exception) {
                        // ignore
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    try {
                        springX.start()
                        springY.start()
                    } catch (e: Exception) {
                        v.scaleX = 1f
                        v.scaleY = 1f
                    }
                }
            }
            false
        }
    }
}
