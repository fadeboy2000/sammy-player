package com.mina.sammyplayer.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.mina.sammyplayer.subs.OpenSubtitles
import com.mina.sammyplayer.subs.SubFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mina.sammyplayer.BuildConfig
import com.mina.sammyplayer.R
import com.mina.sammyplayer.update.UpdateUi

class SettingsActivity : ThemedActivity() {
    /** the style card to focus after the screen was rebuilt in a newly chosen style */
    private var focusStyle: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        focusStyle = savedInstanceState?.getString(STATE_FOCUS)
        val s = app.settings
        val toggles = findViewById<LinearLayout>(R.id.toggles)
        findViewById<ImageView>(R.id.appIcon).setImageResource(style.icon)

        // App 風格: icon, colours and layouts change together; this screen rebuilds itself in the new style.
        val choices = findViewById<LinearLayout>(R.id.themeChoices)
        val cards = Themes.all.map { st ->
            val v = LayoutInflater.from(this).inflate(R.layout.item_theme_choice, choices, false)
            v.findViewById<ImageView>(R.id.banner).setImageResource(st.banner)
            v.findViewById<TextView>(R.id.title).text = (if (st === style) "✔ " else "") + st.label
            v.findViewById<TextView>(R.id.sub).text = st.blurb
            // 像素街機's cards have a hard shadow at the lower right: keep the text on the card's face
            if (style.key == "pixel") v.setPadding(dp(6f).toInt(), dp(6f).toInt(), dp(14f).toInt(), dp(14f).toInt())
            v.focusPop(1.08f)
            v.setOnClickListener {
                if (st === style) { toast("現在就是「${st.label}」"); return@setOnClickListener }
                Themes.use(this, st)
                focusStyle = st.key
                toast("換成「${st.label}」了，回主畫面就會看到新的圖示")
                recreate()
            }
            choices.addView(v)
            st to v
        }

        fun row(label: () -> String, onClick: (refresh: () -> Unit) -> Unit) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_setting_row, toggles, false)
            val t = v.findViewById<TextView>(R.id.title)
            t.text = label()
            if (style.key == "paper") v.focusSlide(dp(8f)) else if (style.key != "blueprint") v.focusPop(1.02f)
            v.setOnClickListener { onClick { t.text = label() }; t.text = label() }
            toggles.addView(v)
        }
        val steps = listOf(5, 10, 15, 30)
        row({ "⏩ 左右鍵快轉秒數：${s.seekStep} 秒" }) { s.seekStep = steps[(steps.indexOf(s.seekStep) + 1) % steps.size] }
        row({ "🔁 播完自動播放同資料夾下一個：${if (s.autoNext) "開" else "關"}" }) { s.autoNext = !s.autoNext }
        row({ "▶ 從資料夾點影片時，直接接續上次進度（不詢問）：${if (s.autoResume) "開" else "關"}" }) { s.autoResume = !s.autoResume }
        row({ "🧩 硬體解碼：${if (s.hwDecode) "開（建議）" else "關（遇到花屏/黑畫面再關）"}" }) { s.hwDecode = !s.hwDecode }
        row({ "🎞 電視更新率跟隨影片：${if (s.matchRate) "開（開播時畫面會黑一下）" else "關"}" }) { s.matchRate = !s.matchRate }
        row({ "🔤 字幕大小：${arrayOf("小", "標準", "大", "特大")[s.subSize.coerceIn(0, 3)]}" }) { s.subSize = (s.subSize + 1) % 4 }
        row({ "🎬 字幕字型：${SubFonts.face(s.subFont).label}" }) { refresh -> pickSubFont { refresh() } }
        row({ "✒️ 字幕粗細：${SubFonts.weights[s.subWeight.coerceIn(SubFonts.weights.indices)]}" }) { refresh -> pickSubWeight { refresh() } }
        val encs = listOf("" to "自動", "UTF-8" to "UTF-8", "Big5" to "繁體 Big5", "GB18030" to "簡體 GBK")
        row({ "🈶 字幕編碼：${encs.firstOrNull { it.first == s.subEncoding }?.second ?: s.subEncoding}" }) {
            s.subEncoding = encs[(encs.indexOfFirst { it.first == s.subEncoding } + 1) % encs.size].first
        }
        row({ "⬆️ 檢查更新（目前 v${BuildConfig.VERSION_NAME}）" }) { UpdateUi.checkNow(this) }
        row({ "🔔 打開 App 時自動檢查新版：${if (s.autoUpdate) "開" else "關"}" }) { s.autoUpdate = !s.autoUpdate; s.skipVersion = "" }

        val key = findViewById<EditText>(R.id.osKey).apply { setText(s.osApiKey) }
        val user = findViewById<EditText>(R.id.osUser).apply { setText(s.osUser) }
        val pass = findViewById<EditText>(R.id.osPass).apply { setText(s.osPass) }
        val langs = findViewById<EditText>(R.id.osLangs).apply { setText(s.osLangs) }
        fun saveOs() {
            s.osApiKey = key.text.toString(); s.osUser = user.text.toString(); s.osPass = pass.text.toString()
            s.osLangs = langs.text.toString().ifBlank { "zh-tw,zh-cn,en" }
        }
        findViewById<TextView>(R.id.btnSave).apply {
            focusPop(1.08f)
            setOnClickListener { saveOs(); toast("已儲存"); finish() }
        }
        val status = findViewById<TextView>(R.id.osStatus)
        findViewById<TextView>(R.id.btnTestOs).apply {
            focusPop(1.08f)
            setOnClickListener {
                saveOs()
                if (s.osApiKey.isBlank()) { status.text = "請先填 API 金鑰"; return@setOnClickListener }
                status.setTextColor(attrColor(R.attr.sText2)); status.text = "測試中…"
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val os = OpenSubtitles(s.osApiKey, s.osUser, s.osPass)
                            val loginMsg = if (s.osUser.isBlank()) "未填帳號（匿名下載）"
                                else runCatching { os.login(); "帳號登入成功" }.getOrElse { "帳號登入失敗：${it.message}（仍可匿名下載）" }
                            val n = os.search("the matrix", null, s.osLangs).size
                            "✔ API 金鑰可用，搜尋到 $n 筆；$loginMsg"
                        }
                    }
                    res.onSuccess { status.setTextColor(attrColor(R.attr.sGood)); status.text = it }
                    res.onFailure { status.setTextColor(attrColor(R.attr.sBad)); status.text = "✘ ${it.message}" }
                }
            }
        }
        findViewById<TextView>(R.id.about).text = "Sammy 播放器 v${BuildConfig.VERSION_NAME} · 風格「${style.label}」 · 播放核心 libVLC（LGPL）· SMB：smbj" +
             " · 字幕字型改作自 Noto、昭源環方、霞鶩文楷、未來熒黑等（OFL）" +
            (if (style.key == "pixel") " · 點陣字 GNU Unifont（OFL）" else "")
        // start on the style in use (or the one just picked), the first thing on the page
        (cards.firstOrNull { it.first.key == (focusStyle ?: style.key) }?.second ?: toggles.getChildAt(0))?.requestFocus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        focusStyle?.let { outState.putString(STATE_FOCUS, it) }
    }

    companion object { private const val STATE_FOCUS = "focus_style" }
}
