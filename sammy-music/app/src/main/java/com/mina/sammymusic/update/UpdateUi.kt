package com.mina.sammymusic.update

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.mina.sammymusic.App
import com.mina.sammymusic.BuildConfig
import com.mina.sammymusic.report.Code
import com.mina.sammymusic.report.Reporter
import com.mina.sammymusic.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/** The dialogs of the self-update. */
object UpdateUi {
    private val app get() = App.instance
    /** A downloaded APK waiting for the user to allow installs in the system settings. */
    private var waitingApk: File? = null

    /** Quiet unless there is a newer version with an APK that was not skipped. */
    fun checkOnStart(a: ComponentActivity) {
        if (Updater.checkedThisRun || !app.settings.autoUpdate) return
        Updater.checkedThisRun = true
        a.lifecycleScope.launch {
            val r = runCatching { Updater.latest() }.getOrNull() ?: return@launch
            if (Updater.isNewer(r) && r.apkUrl != null && r.version != app.settings.skipVersion && !a.isFinishing) offer(a, r, true)
        }
    }

    /** The button in the settings: always says what it found. */
    fun checkNow(a: ComponentActivity) {
        app.say("檢查中…")
        a.lifecycleScope.launch {
            val res = runCatching { Updater.latest() }
            if (a.isFinishing) return@launch
            val r = res.getOrNull()
            when {
                res.isFailure -> a.menu("無法檢查更新", listOf("好" to {}), "${res.exceptionOrNull()?.message ?: "連不上 GitHub"}\n請確認電視有連上網路。")
                r == null || !Updater.isNewer(r) -> a.menu("已經是最新版", listOf("好" to {}), "目前的 v${BuildConfig.VERSION_NAME} 就是最新版本。")
                r.apkUrl == null -> a.menu("新版還沒準備好", listOf("好" to {}), "GitHub 上已經有 v${r.version}，但還沒附上 APK 檔，晚點再試。")
                else -> offer(a, r, false)
            }
        }
    }

    private fun offer(a: ComponentActivity, r: Release, fromStart: Boolean) {
        // the notes are Markdown: drop heading marks, turn list dashes into bullets
        val notes = r.notes.lines().map { it.trim().trimStart('#').trim().replace(Regex("^[-*+]\\s+"), "• ").replace("**", "").replace("`", "") }
            .filter { it.isNotEmpty() }.joinToString("\n").let { if (it.length > 400) it.take(400) + "…" else it }
        val size = if (r.apkSize > 0) "（約 %.0f MB）".format(r.apkSize / 1048576.0) else ""
        a.menu("Sammy 音樂有新版本了", listOfNotNull(
            "下載並更新" to { app.settings.skipVersion = ""; download(a, r) },
            "下次再說" to {},
            if (fromStart) "略過這一版" to { app.settings.skipVersion = r.version; app.say("不再提醒 v${r.version}，可以到設定手動檢查") } else null,
        ), "目前 v${BuildConfig.VERSION_NAME}，新版 v${r.version}$size" + if (notes.isNotEmpty()) "\n\n$notes" else "")
    }

    private fun download(a: ComponentActivity, r: Release) = with(a) {
        val text = label("準備下載…", 15, Pal.DIM)
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = ColorStateList.valueOf(Pal.SUN); progressBackgroundTintList = ColorStateList.valueOf(Pal.CREAM)
        }
        var d: AlertDialog? = null
        val job = lifecycleScope.launch {
            try {
                val apk = Updater.download(a, r) { done, total ->
                    if (total > 0) {
                        bar.progress = (done * 1000 / total).toInt()
                        text.text = "下載中 %d%%（%.1f / %.1f MB）".format(done * 100 / total, done / 1048576.0, total / 1048576.0)
                    } else text.text = "下載中 %.1f MB".format(done / 1048576.0)
                }
                d?.dismiss(); installOrAsk(a, apk)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                d?.dismiss(); Reporter.note(Code.E501, "download", "download: $e"); if (!isFinishing) menu("下載失敗", listOf("好" to {}), e.message ?: "連線中斷，請再試一次")
            }
        }
        val stop = button("取消") { job.cancel(); d?.dismiss(); app.say("已取消下載") }
        val box = column(label("下載 v${r.version}", 18, Pal.CREAM, true), text.apply { setPadding(0, dp(14), 0, dp(6)) }).apply {
            addView(bar, lp(MATCH, dp(20), b = dp(14))); addView(stop, lp(WRAP, WRAP)); gravity = Gravity.START
            setPadding(dp(28), dp(22), dp(28), dp(22)); background = box(Pal.PANEL, dp(18), dp(1), Pal.LINE)
        }
        d = AlertDialog.Builder(a).setView(box).setCancelable(false).create()
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        d.show(); d.window?.setLayout(dp(420), WRAP); stop.requestFocus()
        Unit
    }

    /** Opens the installer, or first asks the user to let this app install apps (Android 8+, once). */
    private fun installOrAsk(a: ComponentActivity, apk: File) {
        if (Updater.canInstall(a)) return Updater.install(a, apk)
        a.menu("需要允許安裝", listOf(
            "前往設定" to {
                waitingApk = apk
                try { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}"))) }
                // some TV boxes have no such screen: let the installer ask the question itself
                catch (e: ActivityNotFoundException) { waitingApk = null; Updater.install(a, apk) }
            },
            "取消" to {},
        ), "第一次更新時，電視要先允許「Sammy 音樂」安裝應用程式。按「前往設定」打開它，再按返回鍵回來，就會繼續更新。")
    }

    /** Carries on an install that was waiting for the permission. */
    fun onResume(a: ComponentActivity) {
        val apk = waitingApk ?: return
        waitingApk = null
        if (!apk.exists()) return
        if (Updater.canInstall(a)) Updater.install(a, apk) else app.say("還沒允許 Sammy 音樂安裝應用程式，更新已暫停")
    }
}
