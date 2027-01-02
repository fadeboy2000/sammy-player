package com.mina.sammyplayer.ui

import android.app.Activity
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.mina.sammyplayer.subs.SubFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The five subtitle typefaces, each row written in its own; [onChanged] runs after another one was picked. */
fun <A> A.pickSubFont(onChanged: () -> Unit) where A : Activity, A : LifecycleOwner {
    val s = app.settings
    lifecycleScope.launch {
        val faces = withContext(Dispatchers.IO) { SubFonts.faces.map { SubFonts.typeface(this@pickSubFont, it.key, s.subWeight) } }
        if (isFinishing) return@launch
        pickList("字幕字型", SubFonts.faces.map { "${it.label}　${it.note}" }, SubFonts.faces.indexOf(SubFonts.face(s.subFont)), faces) { i ->
            val key = SubFonts.faces[i].key
            if (key != s.subFont) { s.subFont = key; onChanged() }
        }
    }
}

/** The three weights, shown in the typeface in use. */
fun <A> A.pickSubWeight(onChanged: () -> Unit) where A : Activity, A : LifecycleOwner {
    val s = app.settings
    lifecycleScope.launch {
        val faces = withContext(Dispatchers.IO) { SubFonts.weights.indices.map { SubFonts.typeface(this@pickSubWeight, s.subFont, it) } }
        if (isFinishing) return@launch
        pickList("字幕粗細", SubFonts.weights.map { "$it　字幕會長這樣 Subtitles look like this" }, s.subWeight, faces) { i ->
            if (i != s.subWeight) { s.subWeight = i; onChanged() }
        }
    }
}
