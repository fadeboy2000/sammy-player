package com.mina.sammyplayer.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.mina.sammyplayer.subs.OpenSubtitles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mina.sammyplayer.BuildConfig
import com.mina.sammyplayer.R

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val s = app.settings
        val toggles = findViewById<LinearLayout>(R.id.toggles)

        val choices = findViewById<LinearLayout>(R.id.iconChoices)
        val cards = AppIcons.all.map { st ->
            val v = LayoutInflater.from(this).inflate(R.layout.item_icon_choice, choices, false)
            v.findViewById<ImageView>(R.id.icon).setImageResource(st.preview)
            v.focusPop(1.08f)
            choices.addView(v)
            st to v
        }
        fun markIcon() {
            val cur = AppIcons.current(this)
            for ((st, v) in cards) v.findViewById<TextView>(R.id.title).text = (if (st === cur) "✔ " else "") + st.label
        }
        markIcon()
        for ((st, v) in cards) v.setOnClickListener {
            if (AppIcons.current(this) === st) { toast("現在就是「${st.label}」"); return@setOnClickListener }
            AppIcons.use(this, st)
            markIcon()
            toast("圖示換成「${st.label}」了，回主畫面就會看到")
        }

        fun row(label: () -> String, onClick: () -> Unit) {
            val v = LayoutInflater.from(this).inflate(R.layout.item_file, toggles, false)
            v.findViewById<android.view.View>(R.id.icon).visibility = android.view.View.GONE
            val t = v.findViewById<TextView>(R.id.title)
            t.text = label()
            v.focusPop(1.02f)
            v.setOnClickListener { onClick(); t.text = label() }
            toggles.addView(v)
        }
        val steps = listOf(5, 10, 15, 30)
        row({ "⏩ 左右鍵快轉秒數：${s.seekStep} 秒" }) { s.seekStep = steps[(steps.indexOf(s.seekStep) + 1) % steps.size] }
        row({ "🔁 播完自動播放同資料夾下一個：${if (s.autoNext) "開" else "關"}" }) { s.autoNext = !s.autoNext }
        row({ "▶ 從資料夾點影片時，直接接續上次進度（不詢問）：${if (s.autoResume) "開" else "關"}" }) { s.autoResume = !s.autoResume }
        row({ "🧩 硬體解碼：${if (s.hwDecode) "開（建議）" else "關（遇到花屏/黑畫面再關）"}" }) { s.hwDecode = !s.hwDecode }
        row({ "🔤 字幕大小：${arrayOf("小", "標準", "大", "特大")[s.subSize.coerceIn(0, 3)]}" }) { s.subSize = (s.subSize + 1) % 4 }
        val encs = listOf("" to "自動", "UTF-8" to "UTF-8", "Big5" to "繁體 Big5", "GB18030" to "簡體 GBK")
        row({ "🈶 字幕編碼：${encs.firstOrNull { it.first == s.subEncoding }?.second ?: s.subEncoding}" }) {
            s.subEncoding = encs[(encs.indexOfFirst { it.first == s.subEncoding } + 1) % encs.size].first
        }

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
                status.setTextColor(getColor(R.color.text2)); status.text = "測試中…"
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
                    res.onSuccess { status.setTextColor(getColor(R.color.wakatake)); status.text = it }
                    res.onFailure { status.setTextColor(getColor(R.color.kin)); status.text = "✘ ${it.message}" }
                }
            }
        }
        findViewById<TextView>(R.id.about).text = "Sammy 播放器 v${BuildConfig.VERSION_NAME} · 播放核心 libVLC（LGPL）· SMB：smbj"
        toggles.getChildAt(0)?.requestFocus()
    }
}
