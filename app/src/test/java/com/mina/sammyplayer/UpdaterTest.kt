package com.mina.sammyplayer

import com.mina.sammyplayer.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun versions() {
        assertEquals(0, Updater.compareVersions("V1.7.0", "1.7.0"))
        assertTrue(Updater.compareVersions("v1.8.0", "1.7.0") > 0)
        assertTrue(Updater.compareVersions("1.10", "1.9.3") > 0)
        assertTrue(Updater.compareVersions("V1.7", "1.7.1") < 0)
        assertEquals(0, Updater.compareVersions(" v2.0 ", "2.0.0"))
    }

    @Test fun release() {
        val r = Updater.parseRelease("""{"tag_name":"V1.8.0","body":"- 自動更新\r\n","assets":[
            {"name":"notes.txt","browser_download_url":"x","size":1},
            {"name":"SammyPlayer-v1.8.0.APK","browser_download_url":"https://e/a.apk","size":123}]}""")
        assertEquals("1.8.0", r.version); assertEquals("https://e/a.apk", r.apkUrl); assertEquals(123L, r.apkSize)
        assertEquals("- 自動更新", r.notes)
        val none = Updater.parseRelease("""{"tag_name":"V1.7.0","body":null,"assets":[]}""")
        assertNull(none.apkUrl); assertEquals("", none.notes)
    }
}
