# SoundLink — Android 無網路近場音訊分享 App

兩台 Android 裝置安裝 SoundLink 後，無需外部 Wi-Fi 或行動網路即可配對直連，連線後雙方可自由切換**「分享我的系統聲音」**與**「收聽對方音訊（靜音 / 開啟 + 音量調整）」**。

## 核心功能
- **近場無網路直連（Nearby Connections）**：透過藍牙探索並自動升級為 Wi-Fi Direct，免 Wi-Fi、免開熱點即可配對傳送即時音訊。
- **區域網 / 模擬器直連（LAN TCP）**：支援同 Wi-Fi 或本機雙模擬器透過 `adb forward` 測試。
- **系統聲音即時擷取**：使用 Android `MediaProjection` + `AudioPlaybackCapture` 前景服務擷取 YouTube / 遊戲 / 瀏覽器等系統音訊。
- **雙向自由控制**：連線後各自決定是否開啟收聽對方音訊、調整音量，並內建測試音源方便快速驗證。

## 建置與本機雙模擬器測試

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
