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

## 模擬器截圖
`tools/emu/start_emu.sh` 開 Android TV 模擬器（AVD sammytv），`tools/emu/drive.py` 自動走完一種風格的每個畫面並截圖，`tools/emu/collage.py` 拼成總覽圖。截圖用的 APK 請用沒有 `secrets.properties` 的副本建置。
