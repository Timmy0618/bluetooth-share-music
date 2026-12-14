# SoundLink — Android 無網路近場音訊分享 App

兩台 Android 裝置安裝 SoundLink 後，無需外部 Wi-Fi 或行動網路即可配對直連，連線後雙方可自由切換**「分享我的系統聲音（可指定特定 App 或全部系統音）」**與**「收聽對方音訊（靜音 / 開啟 + 音量調整）」**。

## 核心功能
- **近場無網路直連（Nearby Connections）**：透過藍牙探索並自動升級為 Wi-Fi Direct，免 Wi-Fi、免開熱點即可配對傳送即時音訊。
- **區域網 / 模擬器直連（LAN TCP）**：支援同 Wi-Fi 或本機雙模擬器透過 `adb forward` 測試。
- **指定 App 音訊分享 & 防回音**：使用 Android 10+ `AudioPlaybackCaptureConfiguration.addMatchingUid()`，可勾選只分享特定 App（如 YouTube、Chrome、遊戲），或分享全部系統聲音（自動排除本 App 防止回音）。
- **雙向自由控制**：連線後各自決定是否開啟收聽對方音訊、調整音量，並內建測試音源方便快速驗證。

## CI/CD 自動產出 APK（GitHub Actions）
- 每次 push 至 `main` 或開 PR，[build-apk.yml](.github/workflows/build-apk.yml) 會自動編譯並上傳 `SoundLink-release-apk` Artifact（可直接在 GitHub **Actions** 分頁下載）。
- `main` 為開發分支，`release` 為發布分支（永遠指向最新已發布版本）。在 `release` 上推送 `v*` 標籤時，會自動建立 **GitHub Release** 並附上 `SoundLink-release.apk`。
- Release APK 以 GitHub Secrets 內的金鑰簽章。v1.2.9 起更換金鑰，從 v1.2.8 或更早版本升級時，需先解除安裝舊版。

## 本機建置與雙模擬器測試

```bash
# 編譯 Debug APK
./gradlew assembleDebug

# 啟動兩台模擬器
~/Library/Android/sdk/emulator/emulator -avd WifiPulse_Pixel -read-only -no-snapshot-save -port 5554 &
~/Library/Android/sdk/emulator/emulator -avd WifiPulse_Pixel -read-only -no-snapshot-save -port 5556 &

# 安裝 APK 至兩台模擬器並打通埠轉發
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5556 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 forward tcp:45678 tcp:45678
```
