package com.mina.sammyplayer.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.AttributeSet
import android.view.View
import com.mina.sammyplayer.subs.Cue
import com.mina.sammyplayer.subs.SubText

/**
 * Plain text subtitles, drawn by the app in its own window. VLC draws them on the thread that shows the frames,
 * and the picture stood still until a 4K-sized line was done; here the picture never waits for them.
 */
class SubtitleView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { strokeJoin = Paint.Join.ROUND }
    private var cues: List<Cue> = emptyList()
    private var em = 0f
    private var gap = 0f
    private var topGap = 0f
    private var dark = false                 // black on white, for the white box over burned-in subtitles
    private class Block(val fill: StaticLayout, val edge: StaticLayout)
    private var bottom: Block? = null
    private var top: Block? = null

    fun show(list: List<Cue>) { if (list != cues) { cues = list; build() } }

    fun setFace(f: Typeface?) { paint.typeface = f ?: Typeface.DEFAULT; build() }

    /** [em]: letter size; [gap]: from the bottom of the screen to the lower edge of the text; [topGap]: the same at the top. */
    fun place(em: Float, gap: Float, topGap: Float, dark: Boolean) {
        val text = em != this.em || dark != this.dark
        if (!text && gap == this.gap && topGap == this.topGap) return
        this.em = em; this.gap = gap; this.topGap = topGap; this.dark = dark
        if (text) build() else invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = build()

    private fun build() {
        val texts = cues.map { SubText.of(it.raw) }
        bottom = block(texts.filter { !it.top }); top = block(texts.filter { it.top })
        invalidate()
    }

    private fun block(texts: List<SubText>): Block? {
        if (texts.isEmpty() || em <= 0 || width <= 0) return null
        val whole = texts.joinToString("\n") { it.text }
        val edge = SpannableString(whole); val fill = SpannableString(whole)
        var at = 0
        for (t in texts) {
            for (s in t.spans) {
                fun put(to: SpannableString, span: Any) = to.setSpan(span, at + s.from, at + s.to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                when (s.kind) {
                    'i' -> { put(edge, StyleSpan(Typeface.ITALIC)); put(fill, StyleSpan(Typeface.ITALIC)) }
                    'b' -> { put(edge, StyleSpan(Typeface.BOLD)); put(fill, StyleSpan(Typeface.BOLD)) }
                    'u' -> put(fill, UnderlineSpan())
                    'c' -> if (!dark) put(fill, ForegroundColorSpan(s.color))
                }
            }
            at += t.text.length + 1
        }
        paint.textSize = em
        val w = (width * 0.92f).toInt()
        fun lay(s: CharSequence) = StaticLayout.Builder.obtain(s, 0, s.length, paint, w)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
        return Block(lay(fill), lay(edge))
    }

    override fun onDraw(c: Canvas) {
        bottom?.let { draw(c, it, height - gap - it.fill.height) }
        top?.let { draw(c, it, topGap) }
    }

    private fun draw(c: Canvas, b: Block, y: Float) {
        c.save()
        c.translate((width - b.fill.width) / 2f, y.coerceIn(0f, maxOf(0f, height - b.fill.height.toFloat())))
        paint.style = Paint.Style.STROKE; paint.strokeWidth = em * 0.09f; paint.color = if (dark) Color.WHITE else Color.BLACK
        b.edge.draw(c)
        paint.style = Paint.Style.FILL; paint.color = if (dark) Color.BLACK else Color.WHITE
        b.fill.draw(c)
        c.restore()
    }
}
