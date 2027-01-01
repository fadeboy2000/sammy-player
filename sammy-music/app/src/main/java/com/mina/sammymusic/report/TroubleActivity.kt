package com.mina.sammymusic.report

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import com.mina.sammymusic.ui.MainActivity
import com.mina.sammymusic.ui.*
import java.io.File

/**
 * Shows what went wrong without a single key press, so that it can be photographed. It runs in a process of its own and
 * is drawn without the graphics chip, because whatever stopped the app must not stop this page as well.
 */
class TroubleActivity : KeyActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val t = Trouble.read(this)
        if (t == null) { open(false); return }
        Trouble.seen(this)
        fun small(s: String) = label(s, 10.5f, Pal.CREAM, lines = 60).apply { typeface = Typeface.MONOSPACE; setLineSpacing(dp(1).toFloat(), 1f) }
        val (left, right) = Trouble.brief(t)
        val go = button("正常開啟") { open(false) }; val clear = button("清除播放紀錄後開啟") { open(true) }
        setContentView(column(
            label("上次 Sammy 音樂卡住或閃退了，請把這個畫面拍下來", 20, Pal.SUN, true),
            label("下面是給開發者看的紀錄，沒有歌名和 NAS 資料。拍好後再選一個方式開啟。", 13, Pal.DIM).apply { setPadding(0, dp(4), 0, dp(10)) },
        ).apply {
            addView(row(go).apply { addView(clear, lp(WRAP, WRAP, l = dp(10))) })
            addView(row().apply { gravity = android.view.Gravity.TOP; setPadding(0, dp(10), 0, 0); addView(small(left), lp(0, MATCH, 1.25f, r = dp(14))); addView(small(right), lp(0, MATCH, 1f)) }, lp(MATCH, 0, 1f))
            setPadding(dp(28), dp(18), dp(20), dp(8)); background = box(Pal.INK, 0)
        })
        go.requestFocus()
    }

    private fun open(clear: Boolean) { startActivity(Intent(this, MainActivity::class.java).putExtra(CLEAR, clear)); finish() }

    companion object { const val CLEAR = "clear" }
}

/** The newest severe trouble, kept in plain files because two processes use them. */
object Trouble {
    private fun file(c: Context) = File(c.filesDir, "last-trouble.txt")
    private fun mark(c: Context) = File(c.filesDir, "last-trouble.seen")
    private fun id(c: Context) = file(c).let { "${it.lastModified()}-${it.length()}" }

    fun read(c: Context): String? = runCatching { file(c).takeIf { it.exists() }?.readText() }.getOrNull()
    fun write(c: Context, s: String) = file(c).writeText(s.take(40_000))
    fun unseen(c: Context) = runCatching { file(c).exists() && mark(c).let { !it.exists() || it.readText() != id(c) } }.getOrDefault(false)
    fun seen(c: Context) { runCatching { mark(c).writeText(id(c)) } }

    fun show(c: Context) = c.startActivity(Intent(c, TroubleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** The facts and the stuck or failed place on the left; what led to it and the other threads on the right. */
    fun brief(t: String): Pair<String, String> {
        fun part(name: String) = t.substringAfter("--- $name ---\n", "").substringBefore("\n---").lines().filter { it.isNotBlank() }
        fun short(s: String) = s.trim().removePrefix("at ").replace("com.mina.sammymusic.", "~").replace("androidx.media3.", "m3.").replace("androidx.recyclerview.widget.", "rv.").take(92)
        val head = t.substringBefore("\n\n").lines().filter { l -> listOf("code", "build", "device", "time", "memory").any { l.startsWith("$it:") } }
        // the time of the freeze, or the exception itself; in a crash there is no part called "main"
        val fact = t.substringAfter("\n\n", "").substringBefore("\n--- ").lines().filter { it.isNotBlank() }
        val main = part("main"); val later = part("main, 0.5 s later")
        val left = head + fact.map(::short) + main.map(::short)
        val same = if (main.isEmpty()) emptyList() else if (later.take(6) == main.take(6)) listOf("0.5 s later: same place") else listOf("0.5 s later:") + later.take(8).map { " " + short(it) }
        val others = ArrayList<String>(); var n = 0
        for (l in part("others")) if (l.trimStart().startsWith("at ")) { if (n++ < 2 && "Object.wait" !in l && "LockSupport" !in l && "Unsafe.park" !in l) others += " " + short(l).take(70) } else { n = 0; others += l.take(60) }
        return left.take(44).joinToString("\n") to (same + part("steps").takeLast(12) + others).take(44).joinToString("\n")
    }
}
