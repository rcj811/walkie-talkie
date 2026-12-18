# 隨身Call（多人手機對講機）

Android App，按住說話、放開收聽。語音用 WebRTC 手機直連，Firebase 負責登入、頻道、誰在線上與「麥克風權」。

## 第一版功能

- Google 帳號登入
- **固定頻道**：管理員在 App 內「管理後台」建立，勾選人員加入
- **臨時頻道**：任何人可開，產生 6 位數代碼給別人加入，最多 6 人；最後一人離開自動關閉
- 按住說話，同一時間只有一人能講，畫面顯示發話者名字與頭像；單次最長 60 秒
- 開始／結束提示音、喇叭／聽筒切換
- 前景服務：鎖屏、退到背景仍可收聽
- 網路切換（Wi-Fi ↔ 4G/5G）、連線失敗自動重連
- 管理員由第一位按下「我是管理員」的人取得，之後可在後台指定其他管理員
- 可選填 TURN 轉接伺服器（管理後台 → 連線設定）

預留擴充：監聽多頻道、全體廣播、公司內網版（Firebase 換成公司主機）。

## 設定 Firebase（只要做一次）

1. Firebase 主控台建立專案
2. Authentication → 啟用 **Google**
3. Realtime Database → 建立（新加坡）
4. Realtime Database → 規則 → 貼上本專案 `database.rules.json` 全部內容 → 發布
5. 專案設定 → 新增 Android 應用程式
   - 套件名稱 `com.rcj811.walkie`
   - SHA-1 `84:8D:96:61:79:4D:F9:55:0C:0C:19:62:B5:FE:53:26:D9:BC:05:DD`
6. 下載 `google-services.json` 放到 `app/src/main/assets/`

## 下載 APK

GitHub → Releases → 最新版 → `walkie-talkie.apk`

## 架構

| 檔案 | 用途 |
|---|---|
| `core/Repo.kt` | 資料庫讀寫（頻道、成員、管理員） |
| `rtc/ChannelSession.kt` | 一個頻道的連線、麥克風權、自動重連 |
| `rtc/RtcEngine.kt` | WebRTC 引擎、回音消除、降噪 |
| `core/Logic.kt` | Opus 參數（FEC 補封包、DTX 省流量）等純邏輯 |
| `database.rules.json` | 資料庫權限規則 |
| `rules-test/` | 規則自動測試（CI 用 Firebase 模擬器跑） |

參考：[GetStream/webrtc-android](https://github.com/GetStream/webrtc-android)（預編譯 WebRTC）、Firebase + WebRTC 信令做法。
