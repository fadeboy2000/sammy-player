package com.mina.sammyplayer.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.mina.sammyplayer.BuildConfig
import com.mina.sammyplayer.R
import com.mina.sammyplayer.ui.app
import com.mina.sammyplayer.ui.attrColor
import com.mina.sammyplayer.ui.dp
import com.mina.sammyplayer.ui.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/** The dialogs of the self-update, sized for a TV remote: the main button has the focus. */
object UpdateUi {
    /** A downloaded APK waiting for the user to allow installs in Settings. */
    private var waitingApk: File? = null

    /** Start-up check from the home screen: quiet unless there is a newer release with an APK not skipped. */
    fun checkOnStart(a: AppCompatActivity) {
        if (Updater.checkedThisRun || !a.app.settings.autoUpdate) return
        Updater.checkedThisRun = true
        a.lifecycleScope.launch {
            val r = runCatching { Updater.latest() }.getOrNull() ?: return@launch
            if (!Updater.isNewer(r) || r.apkUrl == null || r.version == a.app.settings.skipVersion) return@launch
            if (!a.isFinishing) offer(a, r, fromStart = true)
        }
    }

    /** "檢查更新" in Settings: always says what it found. */
    fun checkNow(a: AppCompatActivity) {
        a.toast("檢查中…")
        a.lifecycleScope.launch {
            val res = runCatching { Updater.latest() }
            if (a.isFinishing) return@launch
            res.onFailure { a.say("無法檢查更新", "${it.message ?: "連不上 GitHub"}\n\n請確認電視有連上網路。") }
            res.onSuccess { r ->
                when {
                    !Updater.isNewer(r) -> a.say("已經是最新版", "目前的 v${BuildConfig.VERSION_NAME} 就是最新版本 👍")
                    r.apkUrl == null -> a.say("新版還沒準備好", "GitHub 上已經有 v${r.version}，但還沒附上 APK 檔，晚點再試。")
                    else -> offer(a, r, fromStart = false)
                }
            }
        }
    }

    private fun Activity.say(title: String, msg: String) {
        val d = AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("好", null).show()
        roomy(d)
        focus(d, AlertDialog.BUTTON_POSITIVE)
    }

    /** Puts the remote's focus on a button once the dialog has been laid out (a plain requestFocus could be lost). */
    private fun focus(d: AlertDialog, which: Int) {
        val btn = d.getButton(which) ?: return
        btn.isFocusableInTouchMode = true
        btn.post { btn.requestFocus(); btn.isFocusableInTouchMode = false }
    }

    /** The styles' dialog buttons sit edge to edge with their labels touching: give each some room. */
    private fun Activity.roomy(d: AlertDialog) {
        val gap = dp(10f).toInt(); val padX = dp(16f).toInt()
        for (which in intArrayOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
            val btn = d.getButton(which) ?: continue
            if (btn.visibility != android.view.View.VISIBLE) continue
            btn.setPadding(padX, btn.paddingTop, padX, btn.paddingBottom)
            (btn.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { it.marginStart = gap; btn.layoutParams = it }
        }
    }

    private fun offer(a: AppCompatActivity, r: Release, fromStart: Boolean) {
        // release notes are Markdown: drop heading marks and turn list dashes into bullets
        val notes = r.notes.lines().map { l ->
            l.trim().trimStart('#').trim().replace(Regex("^[-*+]\\s+"), "• ").replace("**", "").replace("`", "")
        }.filter { it.isNotEmpty() }
            .joinToString("\n").let { if (it.length > 500) it.take(500) + "…" else it }
        val size = if (r.apkSize > 0) "（約 %.0f MB）".format(r.apkSize / 1048576.0) else ""
        val msg = "目前 v${BuildConfig.VERSION_NAME} → 新版 v${r.version}$size" + if (notes.isNotEmpty()) "\n\n$notes" else ""
        val b = AlertDialog.Builder(a).setTitle("🎉 Sammy 有新版本了！").setMessage(msg)
            .setPositiveButton("下載並更新") { _, _ -> a.app.settings.skipVersion = ""; download(a, r) }
            .setNegativeButton("下次再說", null)
        if (fromStart) b.setNeutralButton("略過這一版") { _, _ ->
            a.app.settings.skipVersion = r.version
            a.toast("不再提醒 v${r.version}，可以到設定手動檢查")
        }
        val d = b.show()
        a.roomy(d)
        focus(d, AlertDialog.BUTTON_POSITIVE)
    }

    private fun download(a: AppCompatActivity, r: Release) {
        val pad = a.dp(24f).toInt()
        val text = TextView(a).apply {
            text = "準備下載…"; textSize = 18f; setTextColor(a.attrColor(R.attr.sText)); gravity = Gravity.CENTER
        }
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; isIndeterminate = true }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0)
            addView(text); addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.dp(28f).toInt()))
        }
        val job = a.lifecycleScope.launch {
            try {
                val apk = Updater.download(a, r) { done, total ->
                    if (total > 0) {
                        bar.isIndeterminate = false; bar.progress = (done * 1000 / total).toInt()
                        text.text = "下載中 %d%%（%.1f / %.1f MB）".format(done * 100 / total, done / 1048576.0, total / 1048576.0)
                    } else text.text = "下載中 %.1f MB".format(done / 1048576.0)
                }
                text.text = "下載完成，開啟安裝畫面…"
                dialogOf(box)?.dismiss()
                installOrAsk(a, apk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dialogOf(box)?.dismiss()
                a.say("下載失敗", e.message ?: "連線中斷，請再試一次")
            }
        }
        val d = AlertDialog.Builder(a).setTitle("下載 v${r.version}").setView(box).setCancelable(false)
            .setNegativeButton("取消") { _, _ -> job.cancel(); a.toast("已取消下載") }.show()
        box.tag = d
        a.roomy(d)
        focus(d, AlertDialog.BUTTON_NEGATIVE)
    }

    private fun dialogOf(box: LinearLayout) = box.tag as? AlertDialog

    /** Opens the installer, or first asks the user to let Sammy install apps (Android 8+, once). */
    private fun installOrAsk(a: AppCompatActivity, apk: File) {
        if (Updater.canInstall(a)) { Updater.install(a, apk); return }
        val d = AlertDialog.Builder(a).setTitle("需要允許安裝")
            .setMessage("第一次更新時，電視要先允許「Sammy」安裝應用程式。\n\n按「前往設定」→ 把 Sammy 打開 → 按返回鍵回來，就會繼續更新。")
            .setPositiveButton("前往設定") { _, _ ->
                waitingApk = apk
                try {
                    a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
                } catch (e: ActivityNotFoundException) {
                    // some TV boxes have no such screen: let the installer ask the question itself
                    waitingApk = null
                    Updater.install(a, apk)
                }
            }
            .setNegativeButton("取消", null).show()
        a.roomy(d)
        focus(d, AlertDialog.BUTTON_POSITIVE)
    }

    /** Called when any screen comes back: carries on an install that was waiting for the permission. */
    fun onResume(a: AppCompatActivity) {
        val apk = waitingApk ?: return
        waitingApk = null
        if (!apk.exists()) return
        if (Updater.canInstall(a)) Updater.install(a, apk)
        else a.toast("還沒允許 Sammy 安裝應用程式，更新已暫停")
    }
}
