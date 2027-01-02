package com.mina.sammymusic.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammymusic.App
import com.mina.sammymusic.data.Source
import com.mina.sammymusic.data.Track

/** One thing in a list or grid. [key] keeps the focus on the same thing when the list changes. */
sealed class Item(val key: String) {
    class Header(val text: String) : Item("h:$text")
    class Card(key: String, val title: String, val sub: String, val art: String, val seed: String, val long: (() -> Unit)? = null, val open: () -> Unit) : Item(key)
    class Row(val track: Track, val number: Int, val long: (() -> Unit)?, val open: () -> Unit) : Item(track.uri)
    /** a coloured block with big letters, for categories without a picture */
    class Tile(val text: String, val color: Int, val open: () -> Unit) : Item("t:$text")
    class Line(key: String, val text: String, val sub: String, val icon: String, val long: (() -> Unit)? = null, val open: () -> Unit) : Item(key)
}

private fun View.pop(scale: Float) = setOnFocusChangeListener { v, f -> v.animate().scaleX(if (f) scale else 1f).scaleY(if (f) scale else 1f).setDuration(120).start(); v.translationZ = if (f) 10f else 0f }

class ItemAdapter(private val ctx: Context, private val cardWidth: Int = MATCH) : RecyclerView.Adapter<ItemAdapter.Holder>() {
    var items: List<Item> = emptyList(); private set

    class Holder(v: View) : RecyclerView.ViewHolder(v)

    init { setHasStableIds(true) }
    override fun getItemId(i: Int) = items[i].key.hashCode().toLong() * 31 + items.subList(0, i).count { it.key == items[i].key }.coerceAtMost(1)
    override fun getItemCount() = items.size
    override fun getItemViewType(i: Int) = when (items[i]) { is Item.Header -> 0; is Item.Card -> 1; is Item.Row -> 2; is Item.Tile -> 3; is Item.Line -> 4 }

    /** Rows that stay the same are left alone, so the focus is not lost when more results arrive below them. */
    fun set(l: List<Item>) {
        val old = items
        val same = old.zip(l).takeWhile { (a, b) -> (a is Item.Header && b is Item.Header && a.text == b.text) || (a is Item.Row && b is Item.Row && a.track == b.track && a.number == b.number) }.size
        if (old.isNotEmpty() && same == old.size) {
            if (l.size == old.size) return
            items = l; notifyItemRangeInserted(same, l.size - same)
        } else { items = l; notifyDataSetChanged() }
    }

    private fun art(size: Int) = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; id = R_ART; layoutParams = lp(size, size) }

    override fun onCreateViewHolder(p: ViewGroup, type: Int): Holder = with(ctx) {
        val v: View = when (type) {
            0 -> label("", 19, Pal.SUN, true).apply { id = R_TITLE; setPadding(dp(8), dp(16), 0, dp(8)) }
            1 -> column(SquareImage(ctx).apply { id = R_ART },
                label("", 15, Pal.CREAM, true).apply { id = R_TITLE; setTextColor(inks(Pal.CREAM)); isDuplicateParentStateEnabled = true; setPadding(dp(4), dp(8), dp(4), 0) },
                label("", 12, Pal.DIM).apply { id = R_SUB; setTextColor(inks(Pal.DIM)); isDuplicateParentStateEnabled = true; setPadding(dp(4), dp(3), dp(4), dp(4)) },
            ).apply { setPadding(dp(8), dp(8), dp(8), dp(6)); background = focusable(radius = dp(12)); pop(1.05f) }
            2 -> row(label("", 14, Pal.DIM).apply { id = R_NO; gravity = Gravity.CENTER; setTextColor(inks(Pal.DIM)); isDuplicateParentStateEnabled = true; layoutParams = lp(dp(36), WRAP) },
                art(dp(42)),
                column(label("", 16, Pal.CREAM, true).apply { id = R_TITLE; setTextColor(inks(Pal.CREAM, Pal.SUN)); isDuplicateParentStateEnabled = true },
                    label("", 12, Pal.DIM).apply { id = R_SUB; setTextColor(inks(Pal.DIM)); isDuplicateParentStateEnabled = true; setPadding(0, dp(4), 0, 0) },
                ).apply { isDuplicateParentStateEnabled = true; layoutParams = lp(0, WRAP, 1f, l = dp(14)) },
                label("", 13, Pal.DIM).apply { id = R_END; setTextColor(inks(Pal.DIM)); isDuplicateParentStateEnabled = true; setPadding(dp(16), 0, 0, 0) },
            ).apply { setPadding(dp(8), dp(7), dp(18), dp(7)); background = focusable(radius = dp(10)) }
            3 -> label("", 22, Pal.INK, true, 2).apply { id = R_TITLE; gravity = Gravity.BOTTOM or Gravity.START; setPadding(dp(16), dp(12), dp(12), dp(14)); pop(1.06f) }
            else -> row(ImageView(ctx).apply { id = R_ART; layoutParams = lp(dp(26), dp(26), l = dp(10)) },
                label("", 16, Pal.CREAM, true).apply { id = R_TITLE; setTextColor(inks(Pal.CREAM)); isDuplicateParentStateEnabled = true; layoutParams = lp(0, WRAP, 1f, l = dp(16)) },
                label("", 13, Pal.DIM).apply { id = R_END; setTextColor(inks(Pal.DIM)); isDuplicateParentStateEnabled = true; setPadding(dp(16), 0, 0, 0) },
            ).apply { setPadding(dp(8), dp(12), dp(18), dp(12)); background = focusable(radius = dp(10)) }
        }
        if (type != 0) { v.isFocusable = true; v.isClickable = true }
        v.layoutParams = RecyclerView.LayoutParams(if (type == 1) cardWidth else MATCH, if (type == 3) dp(104) else WRAP).apply {
            val m = if (type == 3) dp(8) else dp(3); setMargins(m, m, m, m)
        }
        Holder(v)
    }

    override fun onBindViewHolder(h: Holder, i: Int) {
        val v = h.itemView
        val art = App.instance.art
        fun tv(id: Int) = v.findViewById<TextView>(id)
        fun act(long: (() -> Unit)?, open: () -> Unit) {
            v.setOnClickListener { open() }
            if (long != null) v.setOnLongClickListener { long(); true } else { v.setOnLongClickListener(null); v.isLongClickable = false }
        }
        when (val x = items[i]) {
            is Item.Header -> tv(R_TITLE).text = x.text
            is Item.Card -> { tv(R_TITLE).text = x.title; tv(R_SUB).text = x.sub; art.into(v.findViewById(R_ART), x.art, x.seed); act(x.long, x.open) }
            is Item.Row -> {
                val now = App.instance.playback.current?.uri == x.track.uri
                v.isSelected = now
                tv(R_NO).text = if (now) "♪" else "${x.number}"
                tv(R_TITLE).text = x.track.title; tv(R_SUB).text = x.track.subtitle
                tv(R_END).text = when { x.track.live -> "直播"; x.track.durationMs > 0 -> clock(x.track.durationMs); else -> "" }
                art.into(v.findViewById(R_ART), x.track.art, art.seed(x.track)); act(x.long, x.open)
            }
            is Item.Tile -> {
                tv(R_TITLE).text = x.text
                v.background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), box(x.color, v.dp(14), v.dp(4), android.graphics.Color.WHITE)); addState(intArrayOf(), TilePattern(x.color, x.text.hashCode(), v.dp(14).toFloat()))
                }
                act(null, x.open)
            }
            is Item.Line -> { tv(R_TITLE).text = x.text; tv(R_END).text = x.sub; val d = IconDrawable(x.icon, v.dp(26), if (v.isFocused) Pal.INK else Pal.MINT)
                v.findViewById<ImageView>(R_ART).setImageDrawable(d); v.setOnFocusChangeListener { _, f -> d.color = if (f) Pal.INK else Pal.MINT; d.invalidateSelf() }; act(x.long, x.open) }
        }
    }

    private companion object { const val R_ART = 101; const val R_TITLE = 102; const val R_SUB = 103; const val R_NO = 104; const val R_END = 105 }
}

/** A plain colour with one big quarter record peeking in from the corner. */
private class TilePattern(private val color: Int, seed: Int, private val radius: Float) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); private val rings = 2 + Math.floorMod(seed, 3)
    override fun draw(c: android.graphics.Canvas) {
        val b = android.graphics.RectF(bounds)
        p.color = color; c.drawRoundRect(b, radius, radius, p)
        c.save(); c.clipPath(android.graphics.Path().apply { addRoundRect(b, radius, radius, android.graphics.Path.Direction.CW) })
        for (i in rings downTo 1) { p.color = if (i % 2 == rings % 2) mix(color, Pal.INK, .16f) else color; c.drawCircle(b.right - radius, b.top + radius, b.height() * .72f * i / rings, p) }
        c.restore()
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** A vertical grid; headers, rows and lines take the whole width. */
fun Context.grid(span: Int): Pair<RecyclerView, ItemAdapter> {
    val ad = ItemAdapter(this)
    val rv = RecyclerView(this).apply {
        layoutManager = GridLayoutManager(context, span).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() { override fun getSpanSize(i: Int) = when (ad.items.getOrNull(i)) { is Item.Card, is Item.Tile -> 1; else -> span } }.apply { isSpanIndexCacheEnabled = true; isSpanGroupIndexCacheEnabled = true }
        }
        adapter = ad; itemAnimator = null; clipToPadding = false; clipChildren = false
        setPadding(dp(4), dp(8), dp(20), dp(40)); isFocusable = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    }
    return rv to ad
}

fun Context.shelf(items: List<Item>): RecyclerView = RecyclerView(this).apply {
    layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
    adapter = ItemAdapter(context, dp(150)).apply { set(items) }
    itemAnimator = null; clipToPadding = false; clipChildren = false; isFocusable = false
    setPadding(dp(4), dp(4), dp(20), dp(4))
}

fun cards(a: KeyActivity, list: List<Track>, extra: (Track) -> List<Pair<String, () -> Any>> = { emptyList() }): List<Item> = list.mapIndexed { i, t ->
    Item.Card(t.uri, t.title, t.subtitle, t.art, App.instance.art.seed(t), { trackMenu(a, t, extra(t)) }) { App.instance.playback.play(list, i); PlayerActivity.open(a) }
}

fun rows(a: KeyActivity, list: List<Track>, extra: (Track) -> List<Pair<String, () -> Any>> = { emptyList() }): List<Item> = list.mapIndexed { i, t ->
    Item.Row(t, i + 1, { trackMenu(a, t, extra(t)) }) { App.instance.playback.play(list, i); PlayerActivity.open(a) }
}
