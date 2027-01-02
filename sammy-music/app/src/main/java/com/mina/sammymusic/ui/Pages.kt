package com.mina.sammymusic.ui

import com.mina.sammymusic.BuildConfig
import com.mina.sammymusic.report.Code
import com.mina.sammymusic.report.Reporter
import com.mina.sammymusic.report.Upload
import com.mina.sammymusic.update.UpdateUi
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammymusic.data.Group
import com.mina.sammymusic.data.Han
import com.mina.sammymusic.data.Server
import com.mina.sammymusic.data.ServerStore
import com.mina.sammymusic.data.Source
import com.mina.sammymusic.data.Track
import com.mina.sammymusic.data.Library
import com.mina.sammymusic.net.Audius
import com.mina.sammymusic.net.Radio
import com.mina.sammymusic.smb.Media
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs [f] off the main thread; null when it fails. */
private suspend fun <T> quietly(f: () -> T): T? = withContext(Dispatchers.IO) { try { f() } catch (e: CancellationException) { throw e } catch (e: Exception) { null } }

// ---------------------------------------------------------------- home

class HomePage(a: MainActivity) : Page(a) {
    private val box = a.column()
    private var trending: List<Track>? = null; private var radio: List<Track>? = null
    private var loading: Job? = null
    private var recent: List<Group> = emptyList()   // the newest albums on the NAS

    override fun build(): View {
        box.setPadding(a.dp(8), a.dp(22), 0, a.dp(40)); box.clipChildren = false
        scope.launch { app.library.entries.collectLatest { delay(300); recent = withContext(Dispatchers.Default) { app.library.shelves().recent }; if (view.isAttachedToWindow) fill() } }
        return object : ScrollView(a) {
            // leaves room around the focused card, which grows a little
            override fun computeScrollDeltaToGetChildRectOnScreen(r: android.graphics.Rect): Int { r.inset(0, -a.dp(20)); return super.computeScrollDeltaToGetChildRectOnScreen(r) }
        }.apply { addView(box); isFocusable = false; isVerticalScrollBarEnabled = false }
    }

    override fun onShow() {
        fill()
        if (loading?.isActive != true && (trending == null || radio == null)) loading = scope.launch {
            // each row appears as soon as it is there; a slow radio list does not hold up the songs
            launch { quietly { Audius.trending().take(20) }?.let { trending = it; fill() } }
            launch { quietly { Radio.byCountry("TW").take(20) }?.let { radio = it; fill() } }
        }
    }

    private var drawn: Any? = null
    private var wanted: Pair<Any?, Int>? = null   // where the focus goes once the new rows are laid out

    private fun fill() {
        // Rebuilding takes the focus away for a moment, so only do it when there is something new to show.
        val now = listOf(app.playback.current?.uri, app.playback.player.isPlaying, app.history.all(), app.favorites.all(), recent, if (app.playback.current == null) app.library.entries.value.size else 0, trending, radio)
        if (now == drawn) return
        drawn = now
        // what has the focus now, as "row title / position", so that a refresh does not move it
        val f = box.findFocus()
        val at = f?.let { v -> (0 until box.childCount).firstOrNull { i -> var p: View? = v; while (p != null && p !== box.getChildAt(i)) p = p.parent as? View; p != null } }
            ?.let { i -> box.getChildAt(i).tag to ((box.getChildAt(i) as? RecyclerView)?.let { rv -> rv.findContainingItemView(f)?.let(rv::getChildAdapterPosition) } ?: 0) } ?: wanted
        wanted = at
        box.removeAllViews()
        hero()
        shelf("最近播放", cards(a, app.history.all()) { t -> listOf("從最近播放移除" to { app.history.remove(t.uri); fill() }) })
        shelf("我的最愛", cards(a, app.favorites.all()))
        shelf("NAS 新加入的專輯", recent.map { g -> Item.Card("al:" + g.name, g.name, g.sub, g.art, g.name) { a.push(TracksPage(a, g.name, g.sub, g.art) { g.tracks }) } })
        shelf("Audius 熱門", cards(a, trending ?: emptyList()))
        shelf("台灣電台", cards(a, radio ?: emptyList()))
        if (at != null) for (i in 0 until box.childCount) if (box.getChildAt(i).tag == at.first) {
            val row = box.getChildAt(i)
            if (row is RecyclerView) { row.scrollToPosition(at.second); row.post { wanted = null; (row.findViewHolderForAdapterPosition(at.second)?.itemView ?: row).requestFocus() } } else row.post { wanted = null; row.requestFocus() }   // a view without a size yet cannot take the focus
        }
    }

    private fun shelf(title: String, items: List<Item>) {
        if (items.isEmpty()) return
        box.addView(a.label(title, 19, Pal.CREAM, true).apply { setPadding(a.dp(14), a.dp(18), 0, a.dp(4)) })
        box.addView(a.shelf(items).apply { tag = title }, lp(MATCH, WRAP))
    }

    private fun hero() {
        val t = app.playback.current
        if (t == null) {
            val ready = app.library.entries.value.isNotEmpty()
            val v = a.column(a.label(if (ready) "想聽什麼？" else "把 NAS 裡的音樂搬上電視", 28, Pal.INK, true),
                a.label(if (ready) "你的 ${app.library.entries.value.size} 首歌已經依歌手、專輯、曲風和年代整理好了。" else "連上 NAS、選好音樂資料夾，就會自動依歌手、專輯、曲風整理好。也可以先從「分類」聽 Audius 和網路電台。", 15, Pal.INK, lines = 2).apply { setPadding(0, a.dp(8), a.dp(40), a.dp(16)) },
                a.row(a.button(if (ready) "看分類" else "設定 NAS", if (ready) Icons.GRID else Icons.NAS) { a.tab(if (ready) 1 else 3) }.apply { background = heroButton() }))
            v.setPadding(a.dp(26), a.dp(24), a.dp(20), a.dp(24)); v.background = box(Pal.MINT, a.dp(18)); v.tag = "hero"
            box.addView(v, lp(MATCH, WRAP, l = a.dp(12), r = a.dp(24)))
            return
        }
        val playing = app.playback.player.isPlaying
        val art = android.widget.ImageView(a).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
        app.art.into(art, t.art, app.art.seed(t))
        val v = a.row().apply {
            addView(art, lp(a.dp(120), a.dp(120), r = a.dp(24)))
            addView(a.column(
                a.label(if (playing) "正在播放" else "繼續播放", 14, Pal.INK, true), a.label(t.title, 28, Pal.INK, true).apply { setPadding(0, a.dp(6), 0, a.dp(4)) },
                a.label(t.subtitle, 15, Pal.INK)), lp(0, WRAP, 1f))
            addView(android.widget.ImageView(a).apply { setImageDrawable(IconDrawable(if (playing) Icons.FACES else Icons.PLAY, a.dp(56), Pal.INK)) }, lp(a.dp(56), a.dp(56), l = a.dp(20), r = a.dp(14)))
            setPadding(a.dp(18), a.dp(18), a.dp(18), a.dp(18)); tag = "hero"
            background = android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused), box(Pal.SUN, a.dp(18), a.dp(4), android.graphics.Color.WHITE)); addState(intArrayOf(), box(Pal.MINT, a.dp(18))) }
            isFocusable = true; isClickable = true
            setOnClickListener { if (!app.playback.player.isPlaying) app.playback.go(); PlayerActivity.open(a) }
        }
        box.addView(v, lp(MATCH, WRAP, l = a.dp(12), r = a.dp(24)))
    }

    private fun heroButton() = android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused), box(Pal.SUN, a.dp(10))); addState(intArrayOf(), box(Pal.INK, a.dp(10))) }
}

// ---------------------------------------------------------------- a list of songs

class TracksPage(a: MainActivity, private val title: String, private val sub: String, private val art: String, private val load: () -> List<Track>) : Page(a) {
    private lateinit var ad: ItemAdapter; private lateinit var rv: RecyclerView
    private val state = a.label("載入中…", 16, Pal.DIM, lines = 3)
    private val playAll = a.button("播放全部", Icons.PLAY) { app.playback.setShuffle(false); app.playback.play(list); PlayerActivity.open(a) }
    private val mixAll = a.button("隨機播放", Icons.SHUFFLE) { app.playback.playShuffled(list); PlayerActivity.open(a) }
    private val retry = a.button("再試一次", Icons.REPEAT) { fetch() }
    private var list: List<Track> = emptyList()
    private val repaint: () -> Unit = { val u = app.playback.current?.uri; if (u != marked) { marked = u; ad.notifyItemRangeChanged(0, ad.itemCount, Unit) } }
    private var marked: String? = null

    override fun build(): View {
        val cover = SquareImage(a); app.art.into(cover, art, title)
        val g = a.grid(1); rv = g.first; ad = g.second
        rv.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { app.playback.watch(repaint); repaint() }
            override fun onViewDetachedFromWindow(v: View) = app.playback.unwatch(repaint)
        })
        val side = a.column(cover, a.label(title, 22, Pal.CREAM, true, 3).apply { setPadding(0, a.dp(16), 0, a.dp(4)) }, a.label(sub, 14, Pal.DIM, lines = 2).apply { setPadding(0, 0, 0, a.dp(16)) })
        listOf(playAll, mixAll, retry).forEach { it.gravity = Gravity.START or Gravity.CENTER_VERTICAL; side.addView(it, lp(MATCH, WRAP, b = a.dp(8))); it.visibility = View.GONE }
        side.setPadding(a.dp(18), a.dp(28), a.dp(20), 0)
        fetch()
        return a.row().apply { gravity = Gravity.TOP; addView(side, lp(a.dp(230), MATCH)); addView(FrameLayout(a).apply { addView(rv); addView(state, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER)) }, lp(0, MATCH, 1f)) }
    }

    private fun fetch() {
        state.text = "載入中…"; state.visibility = View.VISIBLE; retry.visibility = View.GONE
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(load) }
            list = r.getOrDefault(emptyList())
            state.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            state.text = r.exceptionOrNull()?.let { "連不上來源，請檢查網路後再試一次" } ?: "這裡目前沒有可以播放的內容"
            val ok = if (list.isEmpty()) View.GONE else View.VISIBLE
            playAll.visibility = ok; mixAll.visibility = if (list.any { it.live }) View.GONE else ok
            if (list.any { it.live }) playAll.visibility = View.GONE
            retry.visibility = if (r.isFailure) View.VISIBLE else View.GONE
            ad.set(rows(a, list))
            if (view.isAttachedToWindow) rv.post { focusIn() }
        }
    }

    override fun firstFocus(): View = when { retry.visibility == View.VISIBLE -> retry; playAll.visibility == View.VISIBLE -> playAll; else -> rv }
}

// ---------------------------------------------------------------- categories

class CategoryPage(a: MainActivity) : Page(a) {
    private val tabs = listOf("歌手", "專輯", "NAS 曲風", "年代", "Audius 曲風", "電台曲風", "電台國家")
    private val chips = tabs.mapIndexed { i, s -> a.button(s) { pick(i) }.apply { setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9)); background = a.focusable(Pal.PANEL, Pal.TOMATO, a.dp(20)) } }
    private lateinit var rv: RecyclerView; private lateinit var ad: ItemAdapter
    private val empty = a.column()
    private var tab = 0
    private var sorting: Job? = null; private var shown: List<Group>? = null

    override fun build(): View {
        val g = a.grid(5); rv = g.first; ad = g.second
        val bar = a.row().apply { setPadding(a.dp(12), a.dp(24), 0, a.dp(8)); chips.forEach { addView(it, lp(WRAP, WRAP, r = a.dp(8))) } }
        empty.gravity = Gravity.CENTER
        empty.addView(a.label("NAS 曲庫還是空的", 22, Pal.CREAM, true)); empty.addView(a.label("先到「我的 NAS」選一個音樂資料夾，這裡就會自動分類。", 15, Pal.DIM).apply { setPadding(0, a.dp(8), 0, a.dp(18)) })
        empty.addView(a.button("前往我的 NAS", Icons.NAS) { a.tab(3) }, lp(WRAP, WRAP))
        // Without a library the online categories are the useful ones.
        tab = if (app.library.entries.value.isEmpty() && app.settings.roots.isEmpty()) 4 else 0
        pick(tab)
        scope.launch { app.library.entries.collectLatest { delay(300); if (tab < 4) pick(tab) } }
        return a.column(android.widget.HorizontalScrollView(a).apply { addView(bar); isHorizontalScrollBarEnabled = false; isFocusable = false }).apply {
            addView(FrameLayout(a).apply { addView(rv); addView(empty) }, lp(MATCH, 0, 1f)) }
    }

    private fun pick(i: Int) {
        val changed = i != tab; tab = i
        chips.forEachIndexed { k, v -> v.isSelected = k == i }
        fun groups(l: List<Group>, kind: String) = l.map { g -> Item.Card("$kind:${g.name}", g.name, g.sub, g.art, g.name) { a.push(TracksPage(a, g.name, if (kind == "al") g.sub else "$kind・${g.sub}", g.art) { g.tracks }) } }
        fun color(n: Int) = Pal.SLEEVES[(n + n / 5 * 2) % Pal.SLEEVES.size]   // shifted per line, so that neighbours differ
        fun online(l: List<Pair<String, String>>, src: String, load: (String) -> List<Track>) = l.mapIndexed { n, (id, name) -> Item.Tile(name, color(n)) { a.push(TracksPage(a, name, src, "") { load(id) }) } }
        fun show(items: List<Item>) {
            empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            ad.set(items)
            if (changed) rv.scrollToPosition(0)
        }
        sorting?.cancel()
        if (i >= 4) {
            shown = null
            val items = when (i) {
                4 -> online(Audius.GENRES, "Audius 本週熱門") { Audius.trending(it) }
                5 -> online(Radio.TAGS, "網路電台", Radio::byTag); else -> online(Radio.COUNTRIES, "網路電台", Radio::byCountry)
            }
            if (changed || ad.items.isEmpty()) show(items)
            return
        }
        if (changed) { shown = null; ad.set(emptyList()); empty.visibility = View.GONE }
        sorting = scope.launch {
            val l = withContext(Dispatchers.Default) { app.library.shelves().run { when (i) { 0 -> artists; 1 -> albums; 2 -> genres; else -> years } } }
            if (l == shown) return@launch
            shown = l
            show(when (i) {
                0 -> groups(l, "歌手"); 1 -> groups(l, "al")
                else -> l.mapIndexed { n, g -> Item.Tile(g.name, color(n)) { a.push(TracksPage(a, g.name, if (i == 2) "NAS 曲風・${g.sub}" else g.sub, g.art) { g.tracks }) } }
            })
        }
    }

    override fun firstFocus(): View = chips[tab]
}

// ---------------------------------------------------------------- search

class SearchPage(a: MainActivity) : Page(a) {
    private val field = a.label("", 24, Pal.CREAM, true)
    private val keys = a.column()
    private lateinit var rv: RecyclerView; private lateinit var ad: ItemAdapter
    private val hint = a.label("", 15, Pal.DIM, lines = 9)
    private var q = ""; private var zhuyin = false; private var job: Job? = null

    override fun build(): View {
        val g = a.grid(1); rv = g.first; ad = g.second
        keypad()
        field.setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12)); field.background = box(Pal.PANEL, a.dp(10))
        val left = a.column().apply { setPadding(a.dp(14), a.dp(24), a.dp(8), 0); addView(field, lp(MATCH, WRAP, b = a.dp(10))); addView(keys, lp(MATCH, WRAP)) }
        show()
        return a.row().apply { gravity = Gravity.TOP; addView(left, lp(a.dp(300), MATCH)); addView(FrameLayout(a).apply { addView(rv); addView(hint, FrameLayout.LayoutParams(a.dp(360), WRAP, Gravity.CENTER)) }, lp(0, MATCH, 1f, l = a.dp(10))) }
    }

    private fun keypad(focus: Int = 0) {
        keys.removeAllViews()
        fun line(vararg v: View) = keys.addView(a.row(*v), lp(MATCH, WRAP, b = a.dp(4)))
        fun key(s: String, f: (View) -> Unit) = a.button(s, onClick = f).apply { setPadding(0, a.dp(8), 0, a.dp(8)); layoutParams = lp(0, WRAP, 1f, r = a.dp(4)) }
        val chars = if (zhuyin) "ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙㄧㄨㄩㄚㄛㄜㄝㄞㄟㄠㄡㄢㄣㄤㄥㄦ" else "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val modes = listOf(key(if (zhuyin) "英數" else "注音") { zhuyin = !zhuyin; keypad(0) }, key("鍵盤") { typeIt() }) + if (a.canListen()) listOf(key("語音") { a.listen { set(it) } }) else emptyList()
        line(*modes.toTypedArray())
        line(key("空格") { set("$q ") }, key("刪除") { set(q.dropLast(1)) }, key("清除") { set("") })
        chars.chunked(if (zhuyin) 7 else 6).forEach { l -> line(*l.map { c -> key("$c") { set(q + c.lowercaseChar()) } }.toTypedArray<View>().let { x -> val n = if (zhuyin) 7 else 6; x + List(n - x.size) { View(a).apply { layoutParams = lp(0, 1, 1f, r = a.dp(4)) } } }) }
        if (keys.isAttachedToWindow) (keys.getChildAt(0) as LinearLayout).getChildAt(focus).requestFocus()
    }

    /** The system keyboard, for whole Chinese words. */
    private fun typeIt() {
        val e = EditText(a).apply { setText(q); setSelection(q.length); setTextColor(Pal.CREAM); textSize = 20f; isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI; hint = "歌名、歌手或專輯"; setHintTextColor(Pal.DIM) }
        val d = android.app.AlertDialog.Builder(a).setView(FrameLayout(a).apply { setPadding(a.dp(20), a.dp(16), a.dp(20), a.dp(16)); addView(e); background = box(Pal.PANEL, a.dp(16)) }).create()
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); d.window?.setGravity(Gravity.TOP)
        e.setOnEditorActionListener { _, _, _ -> set(e.text.toString()); d.dismiss(); true }
        d.setOnCancelListener { set(e.text.toString()) }
        d.show(); e.requestFocus()
        e.postDelayed({ (a.getSystemService(InputMethodManager::class.java)).showSoftInput(e, 0) }, 200)
    }

    private fun set(s: String) { q = s; show() }

    private fun show() {
        field.text = if (q.isEmpty()) "搜尋" else q; field.setTextColor(if (q.isEmpty()) Pal.DIM else Pal.CREAM)
        job?.cancel()
        val word = q.trim()
        if (word.isEmpty()) {
            ad.set(emptyList()); hint.visibility = View.VISIBLE
            hint.text = "打歌名、歌手或專輯。\n\n中文歌可以只打每個字的拼音或注音首字：\n周杰倫 → zjl 或 ㄓㄐㄌ\n\n（拼音、注音首字適用於 NAS 上的歌，Audius 和電台請打完整名稱。）"
            return
        }
        job = scope.launch {
            val mine = withContext(Dispatchers.Default) { app.library.search(word) }
            publish(word, mine, null, null, true)
            if (word.length < 2 || word.any(Han::isZhuyin)) { publish(word, mine, null, null, false); return@launch }
            delay(700)   // wait until the typing stops
            val au = async { quietly { Audius.search(word) } }; val ra = async { quietly { Radio.search(word) } }
            val x = au.await(); publish(word, mine, x, null, true); publish(word, mine, x, ra.await(), false)
        }
    }

    private fun publish(word: String, mine: List<Track>, au: List<Track>?, ra: List<Track>?, more: Boolean) {
        val l = ArrayList<Item>()
        fun section(src: Source, t: List<Track>, max: Int) { if (t.isNotEmpty()) { l += Item.Header("${src.label}（${t.size}）"); l += rows(a, t.take(max)) } }
        section(Source.NAS, mine, 100); section(Source.AUDIUS, au ?: emptyList(), 30); section(Source.RADIO, ra ?: emptyList(), 30)
        ad.set(l)
        hint.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE
        hint.text = if (more) "搜尋中…" else "找不到「$word」"
    }

    override fun firstFocus(): View = keys.getChildAt(2)
}

// ---------------------------------------------------------------- NAS

class NasPage(a: MainActivity) : Page(a) {
    private lateinit var ad: ItemAdapter; private lateinit var rv: RecyclerView
    private val status = a.label("", 14, Pal.DIM, lines = 2)

    override fun build(): View {
        val g = a.grid(1); rv = g.first; ad = g.second
        scope.launch { app.library.status.collectLatest { line() } }
        scope.launch { app.library.entries.collectLatest { line() } }
        scope.launch { app.library.problem.collectLatest { line() } }
        return a.column(a.label("我的 NAS", 26, Pal.CREAM, true).apply { setPadding(a.dp(18), a.dp(26), 0, a.dp(6)) }, status.apply { setPadding(a.dp(18), 0, a.dp(18), a.dp(8)) }).apply { addView(rv, lp(MATCH, 0, 1f)) }
    }

    private fun line() {
        status.text = app.library.status.value ?: app.library.problem.value?.let { "上次掃描沒有完成：$it" }
            ?: if (app.settings.roots.isEmpty()) "連上 NAS 後，選一個或多個音樂資料夾加入曲庫。" else "曲庫共 ${app.library.entries.value.size} 首"
    }

    override fun onShow() {
        line()
        val l = ArrayList<Item>()
        val servers = app.servers.all()
        if (servers.isNotEmpty()) l += Item.Header("伺服器（長按可編輯）")
        servers.forEach { s -> l += Item.Line("s:" + s.id, s.displayName, s.host, Icons.NAS, { a.whenKeyReleased { a.menu(s.displayName, listOf("編輯" to { a.push(ServerPage(a, s)) }, "刪除" to { remove(s) })) } }) { a.push(FolderPage(a, s, s.share)) } }
        l += Item.Line("add", "新增 NAS", "", Icons.PLUS) { a.push(ServerPage(a, null)) }
        val roots = app.settings.roots
        if (roots.isNotEmpty()) {
            l += Item.Header("曲庫裡的音樂資料夾")
            roots.forEach { r -> val s = app.servers.get(r.substringBefore('/')); l += Item.Line("r:$r", r.substringAfter('/'), s?.displayName ?: "", Icons.FOLDER) {
                a.menu(r.substringAfter('/'), listOf("從曲庫移除（不會刪除檔案）" to { app.settings.roots -= r; app.library.scan(); onShow() })) } }
            l += Item.Line("scan", "重新掃描曲庫", "開啟 App 時會自動掃描", Icons.REPEAT) { app.library.scan() }
        }
        ad.set(l)
    }

    private fun remove(s: Server) { app.servers.delete(s.id); app.smb.forget(s.id); app.settings.roots = app.settings.roots.filterNot { it.startsWith(s.id + "/") }; app.library.scan(); onShow() }
    override fun firstFocus(): View = rv
}

class SettingsPage(a: MainActivity) : Page(a) {
    private lateinit var ad: ItemAdapter; private lateinit var rv: RecyclerView

    override fun build(): View {
        val g = a.grid(1); rv = g.first; ad = g.second
        return a.column(a.label("設定", 26, Pal.CREAM, true).apply { setPadding(a.dp(18), a.dp(26), 0, a.dp(6)) }).apply { addView(rv, lp(MATCH, 0, 1f)) }
    }

    override fun onShow() {
        val s = app.settings
        fun on(b: Boolean) = if (b) "開" else "關"
        ad.set(listOfNotNull(
            Item.Header("更新"),
            Item.Line("check", "檢查更新", "目前 v${BuildConfig.VERSION_NAME}", Icons.REPEAT) { UpdateUi.checkNow(a) },
            Item.Line("auto", "開啟 App 時自動檢查", on(s.autoUpdate), Icons.PLAY) { s.autoUpdate = !s.autoUpdate; onShow() },
            Item.Header("播放畫面"),
            Item.Line("light", "輕量繪圖（播放畫面會卡住時使用）", on(s.lightDraw), Icons.FACES) { s.lightDraw = !s.lightDraw; onShow() },
            Item.Header("錯誤回報"),
            Item.Line("report", "自動回報錯誤", on(s.autoReport), Icons.NOTE) { s.autoReport = !s.autoReport; onShow() },
            if (!s.autoReport) null else if (!Upload.ready) Item.Line("test", "上傳", "這一版還沒有上傳金鑰，報告只留在電視裡", Icons.NEXT) {}
            else Item.Line("test", "送出一份測試報告", (Upload.problem ?: "已送出 ${Upload.sent} 份") + "・等待 ${Reporter.box.files().size} 份", Icons.NEXT) { test() },
            Reporter.last?.let { Item.Line("last", "看最近一次的錯誤", "可以拍照傳給開發者", Icons.LIST) { com.mina.sammymusic.report.Trouble.show(a) } },
        ))
    }

    private fun test() { app.say("傳送中…"); scope.launch {
        withContext(Dispatchers.IO) { runCatching { Reporter.write(Code.E001, "test", "") }; Upload.run() }
        app.say(Upload.problem?.let { "沒有送出：$it" } ?: "已送出"); onShow()
    } }
    override fun firstFocus(): View = rv
}

class FolderPage(a: MainActivity, private val s: Server, private val path: String) : Page(a) {
    private lateinit var ad: ItemAdapter; private lateinit var rv: RecyclerView
    private val state = a.label("載入中…", 16, Pal.DIM, lines = 4)
    private val root = "${s.id}/$path"
    private var songs: List<Track> = emptyList()
    private val playAll = a.button("播放這個資料夾", Icons.PLAY) { app.playback.play(songs); PlayerActivity.open(a) }
    private val add = a.button("加入曲庫", Icons.PLUS) { toggle() }

    override fun build(): View {
        val g = a.grid(1); rv = g.first; ad = g.second
        val head = a.row().apply {
            addView(a.column(a.label(if (path.isEmpty()) s.displayName else path.substringAfterLast('/'), 24, Pal.CREAM, true), a.label("${s.displayName}/$path", 12, Pal.DIM).apply { setPadding(0, a.dp(4), 0, 0) }), lp(0, WRAP, 1f))
            addView(playAll, lp(WRAP, WRAP, l = a.dp(8))); addView(add, lp(WRAP, WRAP, l = a.dp(8), r = a.dp(24))); setPadding(a.dp(18), a.dp(24), 0, a.dp(8))
        }
        playAll.visibility = View.GONE; add.visibility = if (path.isEmpty()) View.GONE else View.VISIBLE
        mark(); load()
        return a.column(head).apply { addView(FrameLayout(a).apply { addView(rv); addView(state, FrameLayout.LayoutParams(a.dp(420), WRAP, Gravity.CENTER)) }, lp(MATCH, 0, 1f)) }
    }

    private fun mark() { add.text = if (root in app.settings.roots) "已在曲庫" else "加入曲庫" }

    private fun toggle() {
        if (root in app.settings.roots) app.settings.roots -= root
        else {
            app.settings.roots.firstOrNull { root.startsWith("$it/") }?.let { app.say("上層的「${it.substringAfterLast('/')}」已在曲庫裡"); return }
            app.settings.roots = app.settings.roots.filterNot { it.startsWith("$root/") } + root
            app.say("已加入曲庫，正在背景整理歌曲")
        }
        mark(); app.library.scan()
    }

    private fun load() = scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { if (path.isEmpty()) app.smb.listShares(s) else app.smb.list(s, path) } }
        val l = r.getOrElse { e -> state.text = "打不開：${e.message ?: e.javaClass.simpleName}"; return@launch }
        val files = l.filter { !it.isDir && Media.isAudio(it.name) }.sortedWith(compareBy(Media.naturalOrder) { it.name })
        // songs already in the library bring their real titles along
        val known = withContext(Dispatchers.Default) { app.library.tracks().associateBy { it.uri } }
        songs = files.map { f -> Track.smbUri(s.id, f.path).let { u -> known[u] ?: Library.guess(u, f.path, path).copy(art = u) } }
        ad.set(l.filter { it.isDir }.sortedWith(compareBy(Media.naturalOrder) { it.name }).map { d -> Item.Line(d.path, d.name, "", Icons.FOLDER) { a.push(FolderPage(a, s, d.path)) } } + rows(a, songs))
        playAll.visibility = if (songs.isEmpty()) View.GONE else View.VISIBLE
        state.visibility = if (ad.itemCount == 0) View.VISIBLE else View.GONE; state.text = "這個資料夾裡沒有音樂"
        rv.post { if (view.isAttachedToWindow) focusIn() }
    }

    override fun firstFocus(): View = rv
}

class ServerPage(a: MainActivity, private val old: Server?) : Page(a) {
    private val status = a.label("", 15, Pal.DIM, lines = 3)
    private lateinit var host: EditText

    private fun field(name: String, value: String, secret: Boolean = false): Pair<View, EditText> {
        val e = EditText(a).apply {
            setText(value); setTextColor(inks(Pal.CREAM)); textSize = 17f; isSingleLine = true; setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9)); background = a.focusable(Pal.PANEL)
            inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            // up and down always change the field; on its own the text box sometimes keeps them for its cursor
            setOnKeyListener { v, k, ev ->
                val d = when (k) { android.view.KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; android.view.KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; else -> 0 }
                if (d != 0 && ev.action == android.view.KeyEvent.ACTION_DOWN) v.focusSearch(d)?.requestFocus(d)
                d != 0
            }
        }
        return a.column(a.label(name, 13, Pal.DIM).apply { setPadding(a.dp(4), a.dp(8), 0, a.dp(4)) }, e.apply { layoutParams = lp(MATCH, WRAP) }) to e
    }

    override fun build(): View {
        val (v1, h) = field("NAS 位址（例如 192.168.1.20）", old?.host ?: ""); host = h
        val (v2, u) = field("帳號", old?.user ?: ""); val (v3, p) = field("密碼", old?.pass ?: "", true)
        val (v4, n) = field("顯示名稱（可不填）", old?.name ?: "")
        val save = a.button("連線並儲存", Icons.PLAY) { b ->
            val addr = h.text.toString().trim()
            if (addr.isEmpty()) { status.text = "請先輸入 NAS 位址"; h.requestFocus(); return@button }
            val s = Server(old?.id ?: ServerStore.newId(), n.text.toString().trim(), addr, old?.share ?: "", u.text.toString().trim(), p.text.toString(), old?.domain ?: "")
            status.text = "連線中…"; b.isEnabled = false
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { app.smb.test(s.copy(id = "test-" + s.id)) } }
                b.isEnabled = true
                r.onSuccess { app.smb.forget(s.id); app.servers.save(s); a.pop(); a.push(FolderPage(a, s, s.share)); app.say("已連線，請選擇放音樂的資料夾，再按「加入曲庫」") }
                    .onFailure { status.text = "連線失敗：${it.message ?: it.javaClass.simpleName}"; b.requestFocus() }
            }
        }
        val c = a.column(a.label(if (old == null) "新增 NAS" else "編輯 NAS", 26, Pal.CREAM, true).apply { setPadding(0, 0, 0, a.dp(6)) }, v1, v2, v3, v4)
        c.addView(save, lp(WRAP, WRAP, t = a.dp(16), b = a.dp(10))); c.addView(status); c.setPadding(a.dp(18), a.dp(24), a.dp(40), a.dp(20))
        return ScrollView(a).apply { addView(c, FrameLayout.LayoutParams(a.dp(560), WRAP)); isFocusable = false }
    }

    override fun firstFocus(): View = host
}
