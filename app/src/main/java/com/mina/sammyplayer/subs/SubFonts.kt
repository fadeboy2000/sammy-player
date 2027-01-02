package com.mina.sammyplayer.subs

import android.content.Context
import android.graphics.Typeface
import android.system.Os
import android.util.Log
import java.io.File

/**
 * The typefaces for subtitles: five pairs of a Chinese and an English typeface in three weights, each merged
 * into one file by tools/make_subtitle_fonts.py (assets/subfonts).
 *
 * libVLC on Android finds fonts through fontconfig, which by default looks in /system/fonts and loads every
 * glyph there to see what it covers: the CJK collections alone are half a million. [setup] points it at a
 * configuration that lists folders of ours instead: the chosen font, which [install] puts there, and a folder
 * with what fills its gaps (rarer characters and Hangul in fallback.ttf, links to the system's small fonts for
 * other scripts). Every weight is a family of its own, because VLC tells only normal from bold.
 */
object SubFonts {
    class Face(val key: String, val label: String, val note: String)

    val faces = listOf(
        Face("gothic", "影院黑體", "Cinema Sans · 串流平台感，最清楚"),
        Face("song", "經典宋體", "Classic Serif · 藝術電影、文藝片"),
        Face("round", "溫潤圓體", "Soft Round · 日韓劇、動畫"),
        Face("kai", "文藝楷體", "Literary Kai · 古裝劇、紀錄片"),
        Face("narrow", "俐落窄黑", "Slim Sans · 雙語、長句不擠"),
    )
    val weights = listOf("細", "標準", "粗")
    private val weightKeys = listOf("light", "regular", "bold")
    private val familyWeights = listOf("Light", "Regular", "Bold")

    private const val REV = 2   // raise when the files in assets/subfonts change, so an update replaces the copy
    private const val TAG = "SubFonts"

    private var family: String? = null      // installed last

    fun face(key: String) = faces.firstOrNull { it.key == key } ?: faces[0]
    private fun weight(i: Int) = i.coerceIn(weights.indices)
    private fun asset(f: Face, w: Int) = "subfonts/${f.key}-${weightKeys[weight(w)]}.ttf"

    /** The font for previews in menus; slow the first time (a few MB), so call it off the main thread. */
    fun typeface(ctx: Context, key: String, w: Int): Typeface? =
        runCatching { Typeface.createFromAsset(ctx.assets, asset(face(key), w)) }.getOrNull()

    private fun dir(ctx: Context) = File(ctx.filesDir, "subfonts/chosen")
    private fun baseDir(ctx: Context) = File(ctx.filesDir, "subfonts/base")
    private val systemFonts = Regex("Roboto-Regular|NotoSans(Hebrew|Thai|ThaiUI|Lao|Khmer|Myanmar|Devanagari|Bengali|Tamil|Telugu|Symbols)-(Regular|VF)(-Subsetted)?|NotoNaskhArabic(UI)?-Regular")

    /**
     * After each LibVLC is made (making one points fontconfig at a configuration of its own) and before it
     * plays: fontconfig reads the file this names when VLC opens its first picture. Styled (ASS) subtitles that
     * ask for a font the device does not have get the chosen one too.
     */
    fun setup(ctx: Context) {
        val chosen = family ?: return
        runCatching {
            dir(ctx).mkdirs()
            val cache = File(ctx.cacheDir, "fontconfig").apply { mkdirs() }
            val conf = File(ctx.filesDir, "fonts.conf")
            val text = """<?xml version="1.0"?>
                |<!DOCTYPE fontconfig SYSTEM "fonts.dtd">
                |<fontconfig>
                |<dir>${baseDir(ctx).path}</dir>
                |<dir>${dir(ctx).path}</dir>
                |<cachedir>${cache.path}</cachedir>
                |<match target="pattern"><edit name="family" mode="append_last">
                |<string>$chosen</string><string>SammyFallback</string><string>Roboto</string>
                |</edit></match>
                |</fontconfig>
                |""".trimMargin()
            if (!conf.exists() || conf.readText() != text) conf.writeText(text)
            Os.setenv("FONTCONFIG_FILE", conf.path, true)
        }.onFailure { Log.w(TAG, "setup", it) }
    }

    private fun copy(ctx: Context, asset: String, to: File) {
        if (to.exists()) return
        val tmp = File(ctx.cacheDir, to.name + ".tmp")
        ctx.assets.open(asset).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        check(tmp.renameTo(to)) { "rename" }
    }

    /** Fills the folder of fallback fonts, once. */
    private fun installBase(ctx: Context) {
        val dir = baseDir(ctx).apply { mkdirs() }
        val file = File(dir, "fallback-$REV.ttf")
        if (file.exists()) return
        dir.listFiles()?.forEach { it.delete() }
        File("/system/fonts").listFiles()?.filter { systemFonts.matches(it.nameWithoutExtension) }
            ?.forEach { f -> runCatching { Os.symlink(f.path, File(dir, f.name).path) } }
        copy(ctx, "subfonts/fallback.ttf", file)
    }

    /** Copies the chosen font (only that one) to where VLC finds it. Null: it failed, use the system's font. */
    fun install(ctx: Context, key: String, w: Int): String? {
        family = runCatching { copyFont(ctx, key, w) }.onFailure { Log.w(TAG, "install", it) }.getOrNull()
        return family
    }

    private fun copyFont(ctx: Context, key: String, w: Int): String {
        installBase(ctx)
        val f = face(key)
        val file = File(dir(ctx).apply { mkdirs() }, "${f.key}-${weightKeys[weight(w)]}-$REV.ttf")
        copy(ctx, asset(f, w), file)
        dir(ctx).listFiles()?.forEach { if (it != file) it.delete() }
        return "Sammy" + f.key.replaceFirstChar { it.uppercase() } + familyWeights[weight(w)]
    }
}
