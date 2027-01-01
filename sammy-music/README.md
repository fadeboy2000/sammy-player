# Sammy 音樂

Android TV 音樂播放器（小米盒子）。和同一個程式庫裡的 Sammy Player 是兩個獨立的 App（`com.mina.sammymusic`）。

- **來源**：NAS（SMB）上的音樂、[Audius](https://audius.co)（音樂人自行公開的作品）、[Radio Browser](https://www.radio-browser.info) 目錄裡的網路電台。
- **分類**：NAS 歌手／專輯／曲風／年代，Audius 曲風，電台曲風／國家。
- **搜尋**：一次找三個來源；NAS 上的歌可用每個字的拼音或注音首字（周杰倫 → `zjl`、`ㄓㄐㄌ`），繁簡互通。
- **播放介面**：黑膠唱盤、復古卡帶、頻譜光環、動態歌詞、像素街機、大封面。
- **格式**：MP3、FLAC、M4A(AAC)、AAC、OGG、Opus、WAV。不支援 ALAC、APE、WMA、DSD。
- **歌詞**：歌曲旁同名的 `.lrc`，或檔案內嵌的歌詞。

## 遙控器（播放畫面）

上／下換介面，左／右換歌，OK 叫出控制列，返回先收控制列再離開。停在進度條上按左／右可快轉。

## 建置

Android SDK 36、JDK 17 以上：`./gradlew assembleRelease testReleaseUnitTest`。
簽章需要不進 git 的 `sammy-release.jks` 和 `keystore.properties`（`storePassword`、`keyPassword`）。

## 程式結構

- `data/`：歌曲模型、標籤讀取（`TagReader`）、曲庫掃描（`Library`）、中文搜尋與歌詞（`TextKit`）
- `smb/`：NAS 連線；`SmbDataSource` 讓播放器直接讀 NAS
- `net/`：Audius 與 Radio Browser
- `play/`：播放器、背景播放服務、頻譜分析（`Spectrum`，讀解碼後的聲音，不需要麥克風權限）
- `ui/`：`Pages`（首頁、分類、搜尋、NAS）、`Faces`（六種播放介面；新增一種只要多寫一個 `Face`）
- `tools/`：產生中文對照表、圖示、測試音檔的腳本
