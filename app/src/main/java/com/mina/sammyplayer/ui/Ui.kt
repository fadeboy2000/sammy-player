package com.mina.sammyplayer.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.mina.sammyplayer.App
import com.mina.sammyplayer.R

val Activity.app get() = application as App

fun fmtTime(ms: Long): String {
    if (ms < 0) return "--:--"
    val t = ms / 1000; val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

fun fmtSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

fun fmtAgo(t: Long): String {
    val d = (System.currentTimeMillis() - t) / 1000
    return when {
        d < 60 -> "剛剛"; d < 3600 -> "${d / 60} 分鐘前"; d < 86400 -> "${d / 3600} 小時前"
        d < 86400 * 30 -> "${d / 86400} 天前"; else -> "${d / 86400 / 30} 個月前"
    }
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

/** A colour of the current style (R.attr.sAccent, ...). */
fun Context.attrColor(attr: Int): Int {
    val tv = TypedValue()
    theme.resolveAttribute(attr, tv, true)
    return if (tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) tv.data else getColor(tv.resourceId)
}

fun Context.attrTint(attr: Int): ColorStateList = ColorStateList.valueOf(attrColor(attr))

/** A drawable of the current style (R.attr.sDialogSel, ...); a new copy each time. */
fun Context.attrDrawable(attr: Int): Drawable? {
    val tv = TypedValue()
    if (!theme.resolveAttribute(attr, tv, true) || tv.resourceId == 0) return null
    return ContextCompat.getDrawable(this, tv.resourceId)
}

/** A dimension of the current style in pixels. */
fun Context.attrDimen(attr: Int): Int {
    val tv = TypedValue()
    theme.resolveAttribute(attr, tv, true)
    return TypedValue.complexToDimensionPixelSize(tv.data, resources.displayMetrics)
}

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density

/** Pop-out on focus, the playful TV way. */
fun View.focusPop(scale: Float = 1.06f) {
    val prev = onFocusChangeListener
    setOnFocusChangeListener { v, f ->
        v.animate().scaleX(if (f) scale else 1f).scaleY(if (f) scale else 1f).translationZ(if (f) 12f else 0f).setDuration(120).start()
        prev?.onFocusChange(v, f)
    }
}

/** Slides a row sideways on focus, like a page pulled out of a programme booklet. */
fun View.focusSlide(dx: Float) {
    val prev = onFocusChangeListener
    setOnFocusChangeListener { v, f ->
        v.animate().translationX(if (f) dx else 0f).translationZ(if (f) 6f else 0f).setDuration(120).start()
        prev?.onFocusChange(v, f)
    }
}

/** Single-choice list dialog with big TV-friendly rows; [faces]: each row in a typeface of its own. */
fun Activity.pickList(title: String, items: List<String>, checked: Int = -1, faces: List<Typeface?>? = null, onPick: (Int) -> Unit): AlertDialog {
    val adapter = object : ArrayAdapter<String>(this, R.layout.item_dialog, R.id.text, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getView(position, convertView, parent)
            val t = v.findViewById<TextView>(R.id.text)
            t.text = (if (position == checked) "✔  " else "     ") + items[position]
            faces?.getOrNull(position)?.let { t.typeface = it }
            return v
        }
    }
    val d = AlertDialog.Builder(this).setTitle(title).setAdapter(adapter) { _, i -> onPick(i) }.create()
    d.setOnShowListener {
        d.listView?.let { lv ->
            // AppCompat's dialog list ignores the theme's listSelector, so the row picked with the
            // remote was invisible. Set the highlight explicitly and start on the checked row.
            attrDrawable(R.attr.sDialogSel)?.let { lv.selector = it }
            lv.setDrawSelectorOnTop(false)
            lv.requestFocus()
            lv.setSelection(if (checked in items.indices) checked else 0)
        }
    }
    d.show()
    return d
}

fun Activity.confirm(title: String, msg: String, ok: String = "確定", onOk: () -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setMessage(msg)
        .setPositiveButton(ok) { _, _ -> onOk() }.setNegativeButton("取消", null).show()
}
