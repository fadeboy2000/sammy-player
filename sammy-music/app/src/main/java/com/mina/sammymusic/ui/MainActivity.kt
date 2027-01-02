package com.mina.sammymusic.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.mina.sammymusic.App
import com.mina.sammymusic.report.Reporter
import com.mina.sammymusic.report.Trouble
import com.mina.sammymusic.report.TroubleActivity
import com.mina.sammymusic.update.UpdateUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** One screen inside [MainActivity]. Its view is built once, when it is first shown. */
abstract class Page(val a: MainActivity) {
    val app get() = App.instance
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val view: View by lazy { build() }
    private var lastFocus: View? = null
    protected abstract fun build(): View
    /** called every time the page comes to the front */
    open fun onShow() {}
    /** returns true when the page used the back key itself */
    open fun onBack() = false
    open fun firstFocus(): View = view
    fun remember() { lastFocus = view.findFocus() ?: lastFocus }
    fun focusIn(): Boolean = (lastFocus?.takeIf { it.isAttachedToWindow && it.isShown }?.requestFocus() ?: false) || firstFocus().requestFocus() || view.requestFocus()
}

class MainActivity : KeyActivity() {
    private val app get() = App.instance
    private lateinit var host: FrameLayout
    private lateinit var rail: LinearLayout
    private lateinit var nowArt: ImageView; private lateinit var nowTitle: TextView; private lateinit var nowSub: TextView; private lateinit var now: View
    private val tabs = ArrayList<Pair<View, Page>>()
    private val stack = ArrayList<Page>()
    private var shownArt: String? = null
    private val refresh: () -> Unit = { showNow() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Trouble.unseen(this)) { Trouble.show(this); finish(); return }
        if (intent.getBooleanExtra(TroubleActivity.CLEAR, false)) { intent.removeExtra(TroubleActivity.CLEAR); app.queue.set(emptyList()); app.history.set(emptyList()); app.settings.queueIndex = 0; app.settings.queuePos = 0 }
        rail = column().apply { setPadding(dp(16), dp(26), dp(12), dp(20)) }
        rail.addView(label("Sammy", 27, Pal.TOMATO, true).apply { setPadding(dp(14), 0, 0, 0) })
        rail.addView(label("音樂", 14, Pal.DIM, true).apply { setPadding(dp(14), dp(2), 0, 0); letterSpacing = .4f })
        rail.addView(label("v" + com.mina.sammymusic.BuildConfig.VERSION_NAME, 10, Pal.DIM).apply { setPadding(dp(14), dp(4), 0, dp(10)) })
        listOf(
            Triple("首頁", Icons.HOME, HomePage(this)), Triple("分類", Icons.GRID, CategoryPage(this)),
            Triple("搜尋", Icons.SEARCH, SearchPage(this)), Triple("我的 NAS", Icons.NAS, NasPage(this)),
            Triple("設定", Icons.GEAR, SettingsPage(this)),
        ).forEach { (s, ic, page) ->
            val v = button(s, ic) { open(page) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; background = focusable(); setPadding(dp(14), dp(12), dp(10), dp(12)) }
            tabs += v to page; rail.addView(v, lp(MATCH, WRAP, b = dp(4)))
        }
        rail.addView(View(this), lp(1, 0, 1f))
        nowArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        nowTitle = label("", 13, Pal.CREAM, true).apply { setTextColor(inks(Pal.CREAM)); isDuplicateParentStateEnabled = true }
        nowSub = label("", 11, Pal.DIM).apply { setTextColor(inks(Pal.DIM)); isDuplicateParentStateEnabled = true; setPadding(0, dp(4), 0, 0) }
        now = row().apply {
            addView(nowArt, lp(dp(44), dp(44), r = dp(10)))
            addView(column(nowTitle, nowSub).apply { isDuplicateParentStateEnabled = true }, lp(0, WRAP, 1f))
            setPadding(dp(8), dp(8), dp(8), dp(8)); background = focusable(Pal.PANEL, radius = dp(12))
            isFocusable = true; isClickable = true
            setOnClickListener { PlayerActivity.open(this@MainActivity) }
        }
        rail.addView(now, lp(MATCH, WRAP))
        host = FrameLayout(this)
        setContentView(row().apply { gravity = Gravity.TOP; addView(rail, lp(dp(190), MATCH)); addView(host, lp(0, MATCH, 1f)); background = box(Pal.INK, 0)
            if (app.settings.lightDraw) setLayerType(View.LAYER_TYPE_SOFTWARE, null)   // see SettingsStore.lightDraw
        })
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) { override fun handleOnBackPressed() = back() })
        open(tabs[0].second)
        settle()
        UpdateUi.checkOnStart(this)
    }

    override fun onStart() { super.onStart(); app.playback.watch(refresh); showNow(); stack.lastOrNull()?.onShow() }
    override fun onResume() { super.onResume(); UpdateUi.onResume(this) }
    override fun onStop() { app.playback.unwatch(refresh); app.playback.savePosition(); super.onStop() }
    override fun onDestroy() { tabs.forEach { it.second.scope.cancel() }; stack.forEach { it.scope.cancel() }; super.onDestroy() }

    private fun showNow() {
        val t = app.playback.current
        now.visibility = if (t == null) View.GONE else View.VISIBLE
        if (t == null) return
        nowTitle.text = t.title
        nowSub.text = (if (app.playback.player.isPlaying) "播放中・" else "已暫停・") + app.playback.liveTitle.ifEmpty { t.artist.ifEmpty { t.source.label } }
        if (shownArt != t.uri) { shownArt = t.uri; app.art.into(nowArt, t.art, app.art.seed(t)) }
    }

    /** Shows one of the pages of the side bar and forgets the pages opened on top of it. */
    fun open(p: Page) {
        stack.drop(1).forEach { it.scope.cancel() }; stack.clear(); stack += p
        tabs.forEach { (v, q) -> v.isSelected = q === p }
        show(p); settle()
    }

    /** Gives the focus to the page on top as soon as it is laid out; lists have nothing to focus before that. */
    private fun settle(tries: Int = 25, key: Int = keys) {
        val p = stack.last()
        if (key != keys || p.view.hasFocus()) return   // the user has already moved on
        if (!(p.view.isLaidOut && p.focusIn()) && tries > 0) host.postDelayed({ if (stack.last() === p) settle(tries - 1, key) }, 40)
    }
    private var keys = 0

    fun tab(i: Int) = open(tabs[i].second)

    fun push(p: Page) { stack.last().remember(); stack += p; show(p); settle() }

    fun pop() {
        if (stack.size < 2) return
        stack.removeAt(stack.size - 1).scope.cancel()
        show(stack.last()); settle()
    }

    private fun show(p: Page) { Reporter.step("page ${p.javaClass.simpleName}"); host.removeAllViews(); host.addView(p.view, ViewGroup.LayoutParams(MATCH, MATCH)); p.onShow() }

    private fun back() {
        val p = stack.last()
        when {
            p.onBack() -> {}
            stack.size > 1 -> pop()
            rail.hasFocus() && p === tabs[0].second -> { app.playback.savePosition(); moveTaskToBack(true) }
            rail.hasFocus() -> tab(0)
            else -> tabs.first { it.second === p }.first.requestFocus()
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            keys++
            // Going left to the side bar always lands on the tab that is open.
            if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && !rail.hasFocus()) {
                val f = currentFocus
                if (f != null && f !is android.widget.EditText) {
                    val n = f.focusSearch(View.FOCUS_LEFT)
                    if (n == null || n === f || isIn(n, rail)) { stack.last().remember(); (tabs.firstOrNull { it.first.isSelected } ?: tabs[0]).first.requestFocus(); return true }
                }
            }
            // Inside the side bar up and down stay there, so the card of the current song can be reached.
            if ((e.keyCode == KeyEvent.KEYCODE_DPAD_UP || e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) && rail.hasFocus()) {
                android.view.FocusFinder.getInstance().findNextFocus(rail, currentFocus, if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN)?.requestFocus()
                return true
            }
            // The end of a list is the end: up and down never fall out into the side bar.
            if ((e.keyCode == KeyEvent.KEYCODE_DPAD_UP || e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) && !rail.hasFocus()) {
                val f = currentFocus
                val n = f?.focusSearch(if (e.keyCode == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN)
                // ...nor sideways into whatever is next to the list
                if (n != null && (isIn(n, rail) || beside(f, n))) return true
            }
            if (e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && rail.hasFocus()) { stack.last().focusIn(); return true }
            when (e.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { app.playback.toggle(); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { app.playback.next(); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { app.playback.previous(); return true }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun beside(a: View, b: View): Boolean {
        val p = IntArray(2); val q = IntArray(2); a.getLocationOnScreen(p); b.getLocationOnScreen(q)
        return a.parent is androidx.recyclerview.widget.RecyclerView && a.parent !== b.parent && (q[0] >= p[0] + a.width || q[0] + b.width <= p[0])
    }

    private fun isIn(v: View, g: ViewGroup): Boolean { var p = v.parent; while (p != null) { if (p === g) return true; p = p.parent }; return false }

    private var voice: ((String) -> Unit)? = null
    fun canListen() = voiceIntent().resolveActivity(packageManager) != null
    private fun voiceIntent() = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
    private val ask = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { voice?.invoke(it) }
    }
    fun listen(f: (String) -> Unit) { voice = f; runCatching { ask.launch(voiceIntent()) }.onFailure { app.say("這台裝置沒有語音輸入") } }
}
