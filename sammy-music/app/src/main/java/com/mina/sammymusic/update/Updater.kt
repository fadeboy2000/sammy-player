package com.mina.sammymusic.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import com.mina.sammymusic.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** A published version on GitHub. [apkUrl] is null when no APK was attached to it. */
data class Release(val version: String, val notes: String, val apkUrl: String?, val apkSize: Long)

/**
 * Self-update from GitHub Releases, as in Sammy Player. The two apps share one repository, so this one only looks at
 * tags that start with "music-" and only takes an APK with "music" in its name. Its releases must be marked as
 * "pre-release" on GitHub: Sammy Player asks for the repository's *latest* release, which never is a pre-release.
 * An update installs over the old app only when it is signed with the same key (sammy-release.jks).
 */
object Updater {
    /** The start-up check runs once per process, not every time the home screen comes back. */
    var checkedThisRun = false

    /** Tags look like "V1.7.0", "v1.8.0" or "1.8": compares the numbers, ignoring the prefix and case. */
    fun compareVersions(a: String, b: String): Int {
        fun parts(s: String) = s.trim().removePrefix("v").removePrefix("V").split(Regex("[^0-9]+")).filter { it.isNotEmpty() }
            .map { it.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    fun isNewer(r: Release) = compareVersions(r.version, BuildConfig.VERSION_NAME) > 0

    private const val PREFIX = "music-"

    /** The newest version of this app in GitHub's list of releases, or null when there is none yet. */
    fun parse(json: String): Release? {
        val l = JSONArray(json)
        return (0 until l.length()).map { l.getJSONObject(it) }
            .filter { !it.optBoolean("draft") && it.getString("tag_name").trim().startsWith(PREFIX, ignoreCase = true) }
            .map(::release).maxWithOrNull { x, y -> compareVersions(x.version, y.version) }
    }

    private fun release(o: JSONObject): Release {
        val assets = o.optJSONArray("assets") ?: JSONArray()
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { a -> a.optString("name").let { it.endsWith(".apk", ignoreCase = true) && it.contains("music", ignoreCase = true) } }
        val notes = if (o.isNull("body")) "" else o.optString("body").replace("\r\n", "\n").trim()
        return Release(o.getString("tag_name").trim().substring(PREFIX.length).trimStart('v', 'V'), notes, apk?.getString("browser_download_url"), apk?.optLong("size") ?: 0)
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
        setRequestProperty("User-Agent", com.mina.sammymusic.net.Http.AGENT)
        setRequestProperty("Accept", "application/vnd.github+json")
    }

    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        val c = open(BuildConfig.UPDATE_API)
        try {
            when (c.responseCode) {
                200 -> parse(c.inputStream.bufferedReader().use { it.readText() })
                404 -> throw IOException("GitHub 上找不到更新來源")
                403, 429 -> throw IOException("GitHub 暫時拒絕查詢（太頻繁），等一下再試")
                else -> throw IOException("GitHub 回應 ${c.responseCode}")
            }
        } finally { c.disconnect() }
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "update").apply { mkdirs() }

    /** Removes downloads from earlier runs (after an update installed, or one that was given up). */
    fun cleanup(ctx: Context) { File(ctx.cacheDir, "update").listFiles()?.forEach { it.delete() } }

    /** Downloads the release's APK (reusing a finished earlier download) and reports bytes done / total. */
    suspend fun download(ctx: Context, r: Release, progress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val url = r.apkUrl ?: throw IOException("這一版沒有附 APK")
        val out = File(dir(ctx), "SammyMusic-${r.version}.apk")
        if (out.exists() && r.apkSize > 0 && out.length() == r.apkSize) return@withContext out
        val part = File(out.path + ".part")
        val c = open(url).apply { setRequestProperty("Accept", "application/octet-stream") }
        try {
            if (c.responseCode != 200) throw IOException("下載失敗（${c.responseCode}）")
            val total = c.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 } ?: r.apkSize
            var done = 0L; var last = 0L
            c.inputStream.use { inp ->
                part.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = inp.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n); done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 200) { last = now; withContext(Dispatchers.Main) { progress(done, total) } }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("下載不完整，請再試一次")
            out.delete()
            if (!part.renameTo(out)) throw IOException("存檔失敗")
            out
        } catch (e: Throwable) { part.delete(); throw e } finally { c.disconnect() }
    }

    /** True when the system lets this app open the installer (Android 8+ asks the user once per app). */
    fun canInstall(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /**
     * Hands the APK to the system installer through a PackageInstaller session; the system shows its
     * own "update this app?" screen. Falls back to opening the file when a session can't be made.
     */
    fun install(ctx: Context, apk: File) {
        try {
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(ctx.packageName); setSize(apk.length())
            }
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                apk.inputStream().use { inp -> s.openWrite("base.apk", 0, apk.length()).use { o -> inp.copyTo(o); s.fsync(o) } }
                var flags = PendingIntent.FLAG_UPDATE_CURRENT
                if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
                val sender = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags).intentSender
                s.commit(sender)
            }
        } catch (e: Exception) {
            android.util.Log.w("Updater", "session install failed, opening the APK instead", e)
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** Receives the installer's answer: shows its confirmation screen, or says why it failed. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit  // this process is replaced by the new version
            PackageInstaller.STATUS_FAILURE_ABORTED -> Toast.makeText(ctx, "已取消更新", Toast.LENGTH_SHORT).show()
            else -> {
                val why = when (status) {
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "新版的簽章和目前安裝的不同，無法直接覆蓋"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "電視空間不足"
                    PackageInstaller.STATUS_FAILURE_INVALID -> "下載的 APK 損壞"
                    else -> intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "原因不明"
                }
                Toast.makeText(ctx, "更新失敗：$why", Toast.LENGTH_LONG).show()
            }
        }
    }
}
