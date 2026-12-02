package com.mina.sammyplayer.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.mina.sammyplayer.BuildConfig
import com.mina.sammyplayer.R

class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val s = app.settings
        val toggles = findViewById<LinearLayout>(R.id.toggles)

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
        findViewById<TextView>(R.id.btnSave).apply {
            focusPop(1.08f)
            setOnClickListener {
                s.osApiKey = key.text.toString(); s.osUser = user.text.toString(); s.osPass = pass.text.toString()
                s.osLangs = langs.text.toString().ifBlank { "zh-tw,zh-cn,en" }
                toast("已儲存"); finish()
            }
        }
        findViewById<TextView>(R.id.about).text = "Sammy 播放器 v${BuildConfig.VERSION_NAME} · 播放核心 libVLC（LGPL）· SMB：smbj"
        toggles.getChildAt(0)?.requestFocus()
    }
}
