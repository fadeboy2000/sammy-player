package com.mina.sammymusic.report

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.mina.sammymusic.App
import com.mina.sammymusic.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** The kinds of trouble; the table is explained in docs/錯誤代碼表.md. A code never changes its meaning. */
enum class Code(val severe: Boolean, val label: String) {
    E000(true, "新版本第一次開啟（報到，不是問題）"),
    E001(true, "使用者送出的測試"),
    E101(true, "閃退"),
    E104(true, "原生崩潰"),
    E105(true, "記憶體不足被系統關掉"),
    E106(true, "畫面卡住"),
    E301(true, "歌曲無法播放"),
    E501(false, "檢查更新或下載安裝檔失敗"),
}

/** Report files waiting to be sent: "<time>-<code>-<id>-v<version>.txt". */
class Outbox(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    @Synchronized fun add(code: String, version: String, text: String): File {
        dir.mkdirs()
        val name = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now())) + "-$code-${UUID.randomUUID().toString().take(4)}-v$version.txt"
        // written under another name first, so that a half-written file is never sent
        val tmp = File(dir, "$name.tmp"); tmp.writeText(text.take(MAX_CHARS)); val f = File(dir, name); tmp.renameTo(f)
        files().dropLast(KEEP).forEach { it.delete() }
        return f
    }
    fun files(): List<File> = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().sortedBy { it.name }
    /** One that the other side refuses for good must not hold up the rest. */
    fun setAside(f: File) { val d = File(dir, "failed").apply { mkdirs() }; f.renameTo(File(d, f.name)); d.listFiles().orEmpty().sortedBy { it.name }.dropLast(10).forEach { it.delete() } }

    private companion object { const val KEEP = 30; const val MAX_CHARS = 200_000 }
}

/** What was already reported: severe trouble once in six hours and 20 a day; everything else is only counted. */
class Ledger(private val load: () -> String, private val save: (String) -> Unit) {
    private fun edit(f: (JSONObject) -> Unit) = synchronized(this) { val o = runCatching { JSONObject(load()) }.getOrDefault(JSONObject()); f(o); save(o.toString()) }

    fun allow(sign: String, now: Long): Boolean {
        var ok = false
        edit { o ->
            val seen = o.optJSONObject("seen") ?: JSONObject()
            seen.keys().asSequence().toList().forEach { if (now - seen.getLong(it) >= DAY) seen.remove(it) }
            ok = seen.length() < PER_DAY && (now - seen.optLong(sign, 0) >= REPEAT)
            if (ok) seen.put(sign, now)
            o.put("seen", seen)
        }
        return ok
    }

    fun count(code: String, example: String, now: Long) = edit { o ->
        if (!o.has("since")) o.put("since", now)
        val c = o.optJSONObject("counts") ?: JSONObject(); val e = c.optJSONObject(code) ?: JSONObject().put("n", 0).put("like", JSONArray())
        e.put("n", e.getInt("n") + 1)
        val like = e.getJSONArray("like"); if (like.length() < 3 && (0 until like.length()).none { like.getString(it) == example }) like.put(example)
        o.put("counts", c.put(code, e))
    }

    /** The day's counts as text, once a day; null when it is not time yet or nothing happened. */
    fun digest(now: Long): String? {
        var s: String? = null
        edit { o ->
            val c = o.optJSONObject("counts")
            if (c != null && now - o.optLong("since", now) >= DAY) {
                s = c.keys().asSequence().joinToString("\n") { k -> val e = c.getJSONObject(k); "$k × ${e.getInt("n")}\n" + (0 until e.getJSONArray("like").length()).joinToString("\n") { "  - " + e.getJSONArray("like").getString(it) } }
                o.remove("counts"); o.remove("since")
            }
        }
        return s
    }

    private companion object { const val DAY = 86_400_000L; const val REPEAT = 21_600_000L; const val PER_DAY = 20 }
}

/**
 * Notices trouble and writes it down the way SammyTVBOX does: a code and a few facts, with the stack only for severe
 * trouble, sent by [Upload] to a private repository. Names of songs, folders and servers are left out.
 */
object Reporter {
    private lateinit var app: App
    lateinit var box: Outbox; private set
    private lateinit var ledger: Ledger
    private val steps = ArrayDeque<String>()
    private val sp by lazy { app.getSharedPreferences("report", Context.MODE_PRIVATE) }

    /** The newest severe trouble, to be read on the screen when nothing can be sent. */
    val last: String? get() = Trouble.read(app)

    fun install(a: App) {
        app = a; box = Outbox(File(a.filesDir, "reports"))
        ledger = Ledger({ sp.getString("ledger", "{}")!! }, { sp.edit().putString("ledger", it).apply() })
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { write(Code.E101, sign(e), "thread: ${t.name}\n" + e.stackTraceToString().take(32_000)) }
            system?.uncaughtException(t, e)
        }
        Watchdog.start()
    }

    /** What happened last, without names; part of every severe report. */
    fun step(s: String) = synchronized(steps) { steps += SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + " " + s; while (steps.size > 60) steps.removeFirst() }

    /** Trouble the app survived. */
    fun note(code: Code, sign: String, text: String, onScreen: Boolean = true) { step("$code"); app.scope.launch(Dispatchers.IO) { runCatching { write(code, sign, text, onScreen); Upload.soon() } } }

    /** At the start of the app. */
    fun start() { app.scope.launch(Dispatchers.IO) {
        runCatching { lastExits() }
        if (Upload.ready && sp.getInt("hello", 0) != BuildConfig.VERSION_CODE) runCatching { write(Code.E000, "v${BuildConfig.VERSION_CODE}", ""); sp.edit().putInt("hello", BuildConfig.VERSION_CODE).apply() }
        delay(30_000)
        while (true) {
            runCatching { ledger.digest(System.currentTimeMillis())?.let { if (app.settings.autoReport) box.add("DIGEST", BuildConfig.VERSION_NAME, head("DIGEST", "每日彙總") + "\n" + scrub(it)) } }
            Upload.run(); delay(3 * 3_600_000L)
        }
    } }

    /** Writes the report at once, on the calling thread: the app may be about to end. */
    fun write(code: Code, sign: String, text: String, onScreen: Boolean = true) {
        if (!runCatching { app.settings.autoReport }.getOrDefault(true)) return
        val now = System.currentTimeMillis()
        val deep = Upload.verbose(code.name)
        val send = (code.severe || deep) && (code == Code.E001 || deep || ledger.allow("$code|$sign", now))
        if (!send) ledger.count(code.name, scrub(text.lineSequence().first().take(200)), now)
        val show = onScreen && code.severe && code != Code.E000 && code != Code.E001
        if (!send && !show) return
        val trail = synchronized(steps) { steps.joinToString("\n") }
        val s = scrub(head(code.name, code.label) + "\n" + text + "\n\n--- steps ---\n$trail\n") + if (code == Code.E000 || code == Code.E001) "" else "\n--- logcat (W+) ---\n" + scrub(logcat())
        if (show) Trouble.write(app, s)
        if (send) box.add(code.name, BuildConfig.VERSION_NAME, s)
    }

    private fun head(code: String, label: String): String {
        val rt = Runtime.getRuntime(); val m = ActivityManager.MemoryInfo()
        (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(m)
        return "code: $code\nname: $label\nbuild: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}) / ${Build.SUPPORTED_ABIS.firstOrNull()} / id $device\n" +
            "time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}\n" +
            "memory: free ${m.availMem shr 20} of ${m.totalMem shr 20} MB, java ${(rt.totalMemory() - rt.freeMemory()) shr 20}/${rt.maxMemory() shr 20} MB, threads ${Thread.activeCount()}\n"
    }

    /** Six random letters made on this device; says which box a report is from and nothing else. */
    private val device by lazy { sp.getString("device", null) ?: UUID.randomUUID().toString().take(6).also { sp.edit().putString("device", it).apply() } }
    val tag get() = Build.MODEL.replace(Regex("[^A-Za-z0-9]+"), "").take(16).ifEmpty { "device" } + "-" + device

    private fun logcat(): String = runCatching {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "300", "*:W").redirectErrorStream(true).start()
        Thread { Thread.sleep(3000); p.destroy() }.apply { isDaemon = true }.start()
        p.inputStream.bufferedReader().readText().take(60_000)
    }.getOrElse { "($it)" }

    private fun scrub(s: String) = scrub(s, runCatching { app.servers.all().flatMap { listOf(it.pass, it.user, it.host, it.name) } }.getOrDefault(emptyList()))

    private const val PACKAGE = "com.mina.sammymusic"
    private val SECRET = Regex("(?i)([\\w.-]*(?:password|passwd|pwd|token|cookie|authorization|secret|signature|credential)[\\w.-]*[\"']?\\s*(?:[=:]|%3D|%3A)\\s*[\"']?)([^&\\s\"',;}]+)")
    // names hold spaces, so everything up to the end of the line or the closing quote goes
    private val NAS_PATH = Regex("smb://[^\\n\"]*?(\\.[A-Za-z0-9]{2,5})?(?=[\\n\"]|$)")
    /** Takes out everything about the user's NAS and anything that looks like a secret. */
    fun scrub(s: String, private: List<String>) = private.filter { it.length > 2 }.distinct().fold(s.replace(PACKAGE, "\u0001")) { t, p -> t.replace(p, "***") }.replace("\u0001", PACKAGE)
        .replace(SECRET, "$1***").replace(NAS_PATH) { "smb://***" + it.groupValues[1] }

    /** The same kind of exception from the same place counts as the same trouble. */
    fun sign(e: Throwable): String { val c = generateSequence(e) { it.cause }.take(20).last(); return c.javaClass.name + "|" + c.stackTrace.firstOrNull()?.let { "${it.className}.${it.methodName}" } }

    /** What the system knows about how earlier runs ended (Android 11 and later). */
    private fun lastExits() {
        if (Build.VERSION.SDK_INT < 30) return
        val seen = sp.getLong("exits", 0)
        val l = (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getHistoricalProcessExitReasons(null, 0, 10).filter { it.timestamp > seen }
        l.maxOfOrNull { it.timestamp }?.let { sp.edit().putLong("exits", it).apply() }
        for (x in l) {
            val code = when (x.reason) {
                ApplicationExitInfo.REASON_ANR -> Code.E106
                ApplicationExitInfo.REASON_CRASH_NATIVE -> Code.E104
                ApplicationExitInfo.REASON_LOW_MEMORY -> if (x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) Code.E105 else continue
                else -> continue
            }
            // only the trace of a freeze is text
            val trace = if (code == Code.E106) runCatching { x.traceInputStream?.bufferedReader()?.use { r -> r.readText().take(60_000) } }.getOrNull() else null
            write(code, "exit", "ended: ${Date(x.timestamp)}\nsystem: ${x.description ?: ""}\n${trace ?: ""}", onScreen = code == Code.E104)   // the system only repeats what the watchdog has shown
        }
    }
}

/**
 * Sees when the main thread stops answering. It writes down where it is stuck and, when it does not come back, ends the
 * process: pressing Home keeps a stuck app alive, so opening it again would show the same dead screen.
 */
private object Watchdog {
    private const val STUCK = 6_000L
    private const val GIVE_UP = 15_000L
    @Volatile private var beat = 0L

    fun start() {
        val main = Handler(Looper.getMainLooper())
        Thread({
            var told = false; beat = SystemClock.uptimeMillis() + 12_000; var woke = beat - 12_000   // a cold start may take a while
            while (true) {
                main.post { beat = SystemClock.uptimeMillis() }
                Thread.sleep(1000)
                val now = SystemClock.uptimeMillis()
                if (now - woke > 3000) beat = now   // the whole process was asleep, not only the main thread
                woke = now
                val quiet = now - beat
                if (quiet < STUCK) { told = false; continue }
                if (!told) {
                    told = true
                    val a = stack(); Thread.sleep(500); val b = stack()
                    // stuck twice in handing a picture to the graphics chip: draw more simply from now on
                    if ("HardwareRenderer" in a && "HardwareRenderer" in b) runCatching { App.instance.settings.lightDraw = true }
                    woke = SystemClock.uptimeMillis()
                    runCatching { Reporter.write(Code.E106, a.lineSequence().firstOrNull { "sammymusic" in it } ?: a.take(80), "main thread silent for $quiet ms\n\n--- main ---\n$a\n--- main, 0.5 s later ---\n$b\n--- others ---\n${others()}") }
                    Upload.run()   // now, because an app that always gets stuck never lives long enough to send it later
                    woke = SystemClock.uptimeMillis()
                } else if (quiet > GIVE_UP && !android.os.Debug.isDebuggerConnected()) {
                    runCatching { if (Trouble.unseen(App.instance)) Trouble.show(App.instance) }; Thread.sleep(1500)
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
        }, "watchdog").apply { isDaemon = true }.start()
    }

    private fun stack() = Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "  at $it" }
    private fun others() = Thread.getAllStackTraces().filter { (t, s) -> t !== Looper.getMainLooper().thread && s.isNotEmpty() && t.name != "watchdog" }
        .entries.joinToString("\n") { (t, s) -> "${t.name} (${t.state})\n" + s.take(14).joinToString("\n") { "  at $it" } }.take(24_000)
}
