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
