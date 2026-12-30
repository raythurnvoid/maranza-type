// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.dpToPx
import helium314.keyboard.latin.utils.getPlatformDialogThemeContext

internal fun showComputerPicker(
    strip: SuggestionStripView, names: Array<String>, onSave: (IntArray) -> Unit, onPair: () -> Unit
): AlertDialog {
    val context = getPlatformDialogThemeContext(strip.context)
    val order = names.indices.toMutableList()
    val list = RecyclerView(context).apply { layoutManager = LinearLayoutManager(context) }
    fun move(from: Int, to: Int) {
        order.add(to, order.removeAt(from))
        list.adapter!!.notifyItemMoved(from, to)
    }
    val drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        override fun onMove(view: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            move(from.bindingAdapterPosition, to.bindingAdapterPosition)
            return true
        }
        override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) = Unit
    })
    drag.attachToRecyclerView(list)
    class Row(val layout: LinearLayout) : RecyclerView.ViewHolder(layout) {
        val name = TextView(context).apply {
            setTextColor(ColorUtils.setAlphaComponent(Settings.getValues().mColors.get(ColorType.KEY_TEXT), 0xFF))
            textSize = 17f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
            gravity = Gravity.CENTER_VERTICAL
        }
        val handle = ImageView(context).apply {
            setImageResource(R.drawable.ic_drag_indicator)
            setColorFilter(name.currentTextColor)
        }
    }
    list.adapter = object : RecyclerView.Adapter<Row>() {
        override fun getItemCount() = order.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): Row {
            val row = Row(LinearLayout(context))
            val height = 56.dpToPx(context.resources)
            row.layout.apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
                setPaddingRelative(24.dpToPx(resources), 0, 8.dpToPx(resources), 0)
                addView(row.name, LinearLayout.LayoutParams(0, height, 1f))
                addView(row.handle, height, height)
                setOnClickListener {
                    val index = row.bindingAdapterPosition
                    if (index > 0) {
                        move(index, 0)
                        list.scrollToPosition(0)
                    }
                }
            }
            row.handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) drag.startDrag(row)
                false
            }
            return row
        }

        override fun onBindViewHolder(row: Row, position: Int) {
            val label = names[order[position]]
            row.name.text = label
            row.handle.contentDescription = context.getString(R.string.maranza_move, label)
        }
    }
    val builder = AlertDialog.Builder(context)
        .setTitle(R.string.maranza_computers)
        .setMessage(if (names.isEmpty()) R.string.maranza_empty else R.string.maranza_order)
        .setNegativeButton(android.R.string.cancel, null)
        .setNeutralButton(R.string.maranza_pair) { _, _ -> onPair() }
    if (names.isNotEmpty()) builder.setView(list)
        .setPositiveButton(R.string.maranza_save) { _, _ -> onSave(order.toIntArray()) }
    return strip.showDialogForIme(builder)
}
