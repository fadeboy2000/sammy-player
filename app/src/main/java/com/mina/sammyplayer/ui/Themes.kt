package com.mina.sammyplayer.ui

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import com.mina.sammyplayer.App
import com.mina.sammyplayer.R

/**
 * The five looks of the app. Each one brings its own launcher icon and TV banner (an activity-alias of
 * MainActivity, see AndroidManifest.xml), a colour theme (Theme.Sammy.<Name> in themes.xml) and its own
 * home screen and folder layout. The choice is kept in [com.mina.sammyplayer.data.SettingsStore.uiTheme].
 */
object Themes {
    enum class Browse { LIST, LIST2, GRID3, GRID4 }

    class Style(
        val key: String, val label: String, val blurb: String, val alias: String,
        val theme: Int, val icon: Int, val banner: Int, val home: Int,
        val historyItem: Int, val serverItem: Int, val browse: Browse,
        /** placeholder colours for history pictures */
        val thumbColors: IntArray,
    )

    private fun c(vararg v: Long) = IntArray(v.size) { v[it].toInt() }

    val all = listOf(
        Style("brass", "黃銅劇院", "聚光燈大卡＋橫排", "com.mina.sammyplayer.LauncherBrass",
            R.style.Theme_Sammy_Brass, R.drawable.icon_brass, R.drawable.banner_brass, R.layout.activity_main_brass,
            R.layout.item_history_brass, R.layout.item_server_brass, Browse.LIST,
            c(0xFF7A2A22, 0xFF6E5424, 0xFF31584A, 0xFF5A3768, 0xFF2D4A6B, 0xFF8A4B22)),
        Style("neon", "霓虹夜幕", "左側選單＋格狀", "com.mina.sammyplayer.LauncherNeon",
            R.style.Theme_Sammy_Neon, R.drawable.icon_neon, R.drawable.banner_neon, R.layout.activity_main_neon,
            R.layout.item_history_neon, R.layout.item_server_neon, Browse.GRID4,
            c(0xFF9E1468, 0xFF0F6A8C, 0xFF5126A8, 0xFF8C2D72, 0xFF167566, 0xFF6A2496)),
        Style("paper", "剪紙戲台", "節目單列表", "com.mina.sammyplayer.LauncherPaper",
            R.style.Theme_Sammy_Paper, R.drawable.icon_paper, R.drawable.banner_paper, R.layout.activity_main_paper,
            R.layout.item_history_paper, R.layout.item_server_paper, Browse.LIST,
            c(0xFFC63B2F, 0xFF2F7C82, 0xFFB57412, 0xFF6A4C93, 0xFF3D6E3A, 0xFF9C3F2B)),
        Style("blueprint", "藍圖工坊", "清單＋大預覽", "com.mina.sammyplayer.LauncherBlueprint",
            R.style.Theme_Sammy_Blueprint, R.drawable.icon_blueprint, R.drawable.banner_blueprint, R.layout.activity_main_blueprint,
            R.layout.item_history_blueprint, R.layout.item_server_blueprint, Browse.LIST2,
            c(0xFF1A5A99, 0xFF22689F, 0xFF2B73AD, 0xFF184F85, 0xFF2A5F8F, 0xFF1F6CB0)),
        Style("pixel", "像素街機", "大卡片輪播", "com.mina.sammyplayer.LauncherPixel",
            R.style.Theme_Sammy_Pixel, R.drawable.icon_pixel, R.drawable.banner_pixel, R.layout.activity_main_pixel,
            R.layout.item_history_pixel, R.layout.item_server_pixel, Browse.GRID3,
            c(0xFFE63946, 0xFF3A86FF, 0xFF2A9D8F, 0xFF8338EC, 0xFFFB5607, 0xFFD6246E)),
    )

    fun byKey(k: String?) = all.firstOrNull { it.key == k } ?: all[0]

    fun current(ctx: Context): Style = byKey((ctx.applicationContext as App).settings.uiTheme)

    private fun component(ctx: Context, s: Style) = ComponentName(ctx.packageName, s.alias)

    /** Saves the choice and swaps the launcher entry, so the TV home screen shows the style's icon and banner. */
    fun use(ctx: Context, s: Style) {
        (ctx.applicationContext as App).settings.uiTheme = s.key
        switchLauncher(ctx, s)
        refreshLauncher(ctx)
    }

    /** Puts the launcher entry back in line with the saved choice (e.g. after an update that renamed the entries). */
    fun syncLauncher(ctx: Context) {
        val s = current(ctx)
        val pm = ctx.packageManager
        val ok = all.all { o ->
            val st = pm.getComponentEnabledSetting(component(ctx, o))
            val on = st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || (st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && o === all[0])
            on == (o === s)
        }
        if (!ok) switchLauncher(ctx, s)
    }

    /** Turns the chosen entry on before the others off, so the launcher never sees the app without an entry. */
    private fun switchLauncher(ctx: Context, s: Style) {
        val pm = ctx.packageManager
        pm.setComponentEnabledSetting(component(ctx, s), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        for (o in all) if (o !== s)
            pm.setComponentEnabledSetting(component(ctx, o), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
    }

    /**
     * TV launchers keep showing the old banner until they restart (seen on the stock Android TV launcher).
     * While we are in front the launcher sits in the background, so ending its process makes HOME start it
     * fresh with the new icon. Where that is not allowed (Android 14+, or a protected launcher) nothing
     * happens and the new icon shows after the next restart of the box.
     */
    private fun refreshLauncher(ctx: Context) {
        val home = ctx.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName ?: return
        if (home == "android" || home == ctx.packageName) return  // "android": no default launcher chosen
        runCatching { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(home) }
    }
}

/** Every screen wears the chosen style; a screen left open behind Settings changes when it comes back. */
abstract class ThemedActivity : AppCompatActivity() {
    protected lateinit var style: Themes.Style

    override fun onCreate(savedInstanceState: Bundle?) {
        style = Themes.current(this)
        setTheme(style.theme)
        super.onCreate(savedInstanceState)
    }

    override fun onRestart() {
        super.onRestart()
        if (Themes.current(this) !== style) recreate()
    }

    override fun onResume() {
        super.onResume()
        com.mina.sammyplayer.update.UpdateUi.onResume(this)
    }

    override fun onContentChanged() {
        super.onContentChanged()
        findViewById<View>(android.R.id.content)?.let { letGlowsShow(it) }
    }

    /**
     * A glowing title (霓虹夜幕) draws its glow, and its italic overhang, a little past its own edges.
     * Its parents would cut that off as a hard box, so the two layouts above it let it draw there.
     */
    private fun letGlowsShow(v: View) {
        if (v is TextView && v.shadowRadius >= 4f) {
            var p: ViewParent? = v.parent
            var levels = 0
            while (levels < 2 && p is ViewGroup && p !is ScrollView && p !is RecyclerView) {
                p.clipChildren = false
                p = p.parent
                levels++
            }
        }
        if (v is ViewGroup && v !is RecyclerView) for (i in 0 until v.childCount) letGlowsShow(v.getChildAt(i))
    }

    // A long press of OK fires while the key is still down. A menu that opens right then never got the
    // remote's keys on Android 9 (it stayed on screen, dead), so such a menu waits for the key to come up.
    private var confirmHeld = false
    private var afterRelease: (() -> Unit)? = null

    /** Runs [action] now, or once OK is let go when a long press of OK is what led here. */
    fun whenKeyReleased(action: () -> Unit) {
        if (confirmHeld) afterRelease = action else action()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val confirm = event.keyCode in CONFIRM_KEYS
        if (confirm && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) confirmHeld = true
        val handled = super.dispatchKeyEvent(event)
        if (confirm && event.action == KeyEvent.ACTION_UP) {
            confirmHeld = false
            afterRelease?.let { a -> afterRelease = null; window.decorView.post(a) }
        }
        return handled
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) { confirmHeld = false; afterRelease = null }
    }

    private companion object {
        val CONFIRM_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE)
    }
}
