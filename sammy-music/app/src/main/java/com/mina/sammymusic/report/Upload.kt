package com.mina.sammymusic.report

import android.os.Build
import android.util.Base64
import com.mina.sammymusic.App
import com.mina.sammymusic.BuildConfig
import com.mina.sammymusic.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Puts the reports into the inbox of a private GitHub repository. The key comes from the build (GitHub secret
 * LOG_UPLOAD_TOKEN) and may only touch that one repository; a build without it keeps the reports on the device.
 * A file is deleted here only once GitHub has it.
 */
object Upload {
    private const val MASK = "sammymusic-problem-log"
    private const val CONTROL_EVERY = 6 * 3_600_000L
    private val sp by lazy { App.instance.getSharedPreferences("report", 0) }
    private val key by lazy { unmask(BuildConfig.LOG_KEY) }
    val ready get() = key.isNotEmpty() && (BuildConfig.LOG_API != GITHUB || !emulator)
    private val emulator = Build.FINGERPRINT.orEmpty().let { it.startsWith("generic") || "emulator" in it } || "sdk" in Build.PRODUCT.orEmpty()
    private const val GITHUB = "https://api.github.com"
    /** Why the last attempt did not work; null when it did. */
    @Volatile var problem: String? = null; private set
    @Volatile private var coming = false

    /** Hides the key from a plain text search of the APK, nothing more. */
    fun unmask(hex: String) = runCatching { String(ByteArray(hex.length / 2) { (hex.substring(it * 2, it * 2 + 2).toInt(16) xor MASK[it % MASK.length].code).toByte() }) }.getOrDefault("")

    /** A moment later, so that several reports go together. */
    fun soon() { if (!ready || coming) return; coming = true; App.instance.scope.launch(Dispatchers.IO) { delay(20_000); coming = false; run() } }

    enum class Result { DONE, RETRY, REFUSED }
    fun judge(http: Int, same: () -> Boolean) = when (http) {
        200, 201 -> Result.DONE
        422 -> if (same()) Result.DONE else Result.REFUSED   // "already there" looks the same as "not acceptable"
        400, 413 -> Result.REFUSED
        else -> Result.RETRY
    }

    @Synchronized fun run() {
        if (!ready || !App.instance.settings.autoReport) return
        problem = try {
            control()
            var why: String? = null
            for (f in Reporter.box.files().take(10)) {
                val data = f.readBytes(); val path = "inbox/${f.name.take(4)}-${f.name.substring(4, 6)}/${f.name.removeSuffix(".txt")}-${Reporter.tag}.txt"
                val body = JSONObject().put("message", f.name.removeSuffix(".txt")).put("content", Base64.encodeToString(data, Base64.NO_WRAP)).toString()
                val http = call("PUT", path, body).first
                when (judge(http) { call("GET", path).let { it.first == 200 && it.second.contentEquals(data) } }) {
                    Result.DONE -> { f.delete(); sp.edit().putInt("sent", sp.getInt("sent", 0) + 1).apply() }
                    Result.REFUSED -> Reporter.box.setAside(f)
                    Result.RETRY -> { why = if (http == 401 || http == 403 || http == 404) "上傳金鑰失效（$http）" else "GitHub 回應 $http"; break }
                }
            }
            why
        } catch (e: Exception) { "連不上 GitHub" }
    }

    val sent get() = sp.getInt("sent", 0)

    /** control.json in the repository can ask for full reports of one code until a date: {"verbose": {"E301": "2027-02-01"}} */
    private fun control() {
        val now = System.currentTimeMillis()
        if (now - sp.getLong("controlAt", 0) in 0 until CONTROL_EVERY) return
        val (http, b) = call("GET", "control.json")
        if (http == 200 || http == 404) sp.edit().putString("control", if (http == 200) String(b) else "{}").putLong("controlAt", now).apply()
    }
    fun verbose(code: String) = runCatching { asks(sp.getString("control", "{}")!!, code, java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())) }.getOrDefault(false)
    fun asks(json: String, code: String, today: String) = JSONObject(json).optJSONObject("verbose")?.let { v -> listOf(code, "*").any { v.optString(it) >= today } } ?: false

    private fun call(method: String, path: String, body: String? = null): Pair<Int, ByteArray> {
        val c = URL("${BuildConfig.LOG_API}/repos/${BuildConfig.LOG_REPO}/contents/$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.setRequestProperty("Authorization", "Bearer $key"); c.setRequestProperty("User-Agent", Http.AGENT); c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("Accept", if (method == "GET") "application/vnd.github.raw+json" else "application/vnd.github+json")
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val http = c.responseCode
            return http to (if (http < 400) c.inputStream.use { it.readBytes() } else ByteArray(0))
        } finally { c.disconnect() }
    }
}
