# Sammy 播放器（Android TV / 小米盒子）

SMB 區域網路影片播放器。Kotlin + libVLC（播放）+ smbj（SMB2/3）+ 本機 HTTP 串流轉接。

## 建置
需要 JDK 17+、Android SDK（platform 36、build-tools 36）。
```
./gradlew assembleRelease   # 輸出 app/build/outputs/apk/release/app-release.apk
```
簽章用的 `sammy-release.jks` 和存放密碼的 `keystore.properties`（內容 `storePassword=…`、`keyPassword=…`；兩者都已列入 .gitignore，不進版本庫）放在專案根目錄；之後的更新版必須用同一把金鑰簽，才能直接覆蓋安裝。

## 整合測試（需要本機 Samba）
`SAMMY_SMB_TEST=1 SAMMY_FFPROBE=1 ./gradlew testReleaseUnitTest`

## 預先寫入 OpenSubtitles 帳號（選用）
在專案根目錄放 `secrets.properties`（已列入 .gitignore，不要放進備份或版本庫）：
```
OS_API_KEY=你的 API 金鑰
OS_USER=帳號
OS_PASS=密碼
```
建置時會以簡單混淆（不是加密）寫進 APK，App 啟動時存進設定（每組新值只寫一次，之後在設定頁的修改會保留）。沒有這個檔案就不寫入，電視上已存的帳號不受影響。

## 五種風格（v1.6.0 起）
黃銅劇院、霓虹夜幕、剪紙戲台、藍圖工坊、像素街機。每種風格有自己的圖示與電視橫幅（AndroidManifest.xml 裡每種一個 activity-alias）、配色（`res/values/themes.xml` 的 `Theme.Sammy.<名稱>`）和首頁版面（`activity_main_<名稱>.xml`），清單在 `ui/Themes.kt`。
改配色時改 `tools/gen_themes.py` 再執行 `python3 tools/gen_themes.py app/src/main/res`，不要直接改產生出來的檔案。
圖示和橫幅的原始程式在專案外的 `art/stage/`（原始碼壓縮檔裡有）。

## 字幕字型、粗細與位置（v1.9.1 起）
五組中英文字型（影院黑體、經典宋體、溫潤圓體、文藝楷體、俐落窄黑）各有細、標準、粗，放在 `app/src/main/assets/subfonts`，由 `tools/make_subtitle_fonts.py` 從開放授權（OFL）的字型裁切、合併而成；來源與授權全文在同一個資料夾的 `OFL.txt`。字型檔改過要把 `subs/SubFonts.kt` 的 `REV` 加一。
VLC 靠 fontconfig 找字型；`SubFonts.setup()` 讓它只看 App 自己的資料夾，不去掃描系統的大型 CJK 字型（很慢）。
字幕位置存成「離螢幕底部的千分比」，靠移動 VLC 的字幕 Surface，可以放進上下黑邊。

## 模擬器截圖
`tools/emu/start_emu.sh` 開 Android TV 模擬器（AVD sammytv），`tools/emu/drive.py` 自動走完一種風格的每個畫面並截圖，`tools/emu/collage.py` 拼成總覽圖。截圖用的 APK 請用沒有 `secrets.properties` 的副本建置。

## 自動更新（v1.8.0 起）

打開 App 時會查 GitHub 上這個 repo 的最新 Release（`releases/latest`，不含草稿與預發佈），版本號比目前新、而且有附 `.apk` 檔，就跳出提示，可以直接下載並交給系統安裝；設定頁也能手動「檢查更新」或關掉自動檢查。

發佈新版的步驟：
1. 改 `app/build.gradle.kts` 的 `versionCode`（遞增）與 `versionName`，用同一把 `sammy-release.jks` 建置。
2. 在 GitHub 建 Release，tag 用版本號（`v1.8.0` 或 `V1.8.0` 都可以，大小寫與 v 前綴會忽略），把 APK 檔附上去。說明欄（Markdown）會顯示在電視的更新提示裡。

第一次更新時電視會要求允許 Sammy「安裝不明應用程式」，之後就不用。測試時可用 `-PupdateApi=<網址>` 換掉查詢的網址。

## 播放順暢度（v1.9.0 起）

libVLC 3 在顯示影像的執行緒上畫字幕，而且以影片的尺寸畫：4K 影片每換一句字幕，影像都要等它畫完，超過一格的時間（24 格影片是 42 毫秒）就會停格、掉格。所以 `PlayerActivity.vlcOptions()` 關掉字幕陰影；加任何會讓字幕多畫一層的效果（陰影、背景、粗外框、合成粗體）之前，先想到這件事。

v1.9.3 起，純文字字幕不再交給 VLC：外掛的 SRT/VTT 檔由 `subs/Cues.kt` 讀取，MKV 內嵌的文字軌由 `subs/MkvSubs.kt` 從 `StreamServer` 送往 VLC 的資料裡順便取出，都由 `ui/SubtitleView.kt` 畫在 App 自己的視窗上，影像不用等。這時 VLC 的字幕軌是關的，所以讀寫目前字幕要用 `PlayerActivity` 的 `spu()`／`selectSpu()`，不要直接用 `spuTrack`。ASS 特效字幕、圖片字幕（PGS 等）、MP4 內嵌字幕仍由 VLC 畫。「播放資訊」會顯示目前是誰畫的。

- 播放中「更多 → 播放資訊」顯示影片格數、電視更新率、已顯示與掉格數。掉格數會增加，是盒子來不及；沒增加但平移鏡頭仍抖，是更新率不合（24 格放在 60Hz）。
- 「電視更新率跟隨影片」（預設關）由 `ui/FrameRate.kt` 挑選顯示模式。
