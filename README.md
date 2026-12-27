# VRing Pulse — Android Studio Kotlin Project

Full native Android Studio project combining the **VRing Pulse** real-time UI with a real Kotlin `BluetoothGatt` BLE driver (`VRingBleManager.kt`) built for VRing / Da Rings hardware (`0xFDDA` / `FDD1`–`FDD3`).

## How to Run in Android Studio
1. Unzip `vring-pulse-android-studio.zip`.
2. Open **Android Studio** → **Open** → select the unzipped `vring-pulse-android-studio` folder.
3. Let Gradle Sync finish (uses Kotlin 1.9.24, AGP 8.5.2, compileSdk 34).
4. Plug in your Android phone (with USB Debugging enabled) or start an emulator, then click **Run ▶**.
5. Tap **Pair VRing** to grant Bluetooth permissions and connect directly over native `BluetoothGatt` — or keep exploring immediately in Live Simulator mode.

## Key Files
- `app/src/main/java/com/vringpulse/app/VRingBleManager.kt` — Native BLE scanner, auto-reconnect, 30s `setTime` keep-alive, `FD DA 10` frame decoder (HR `0x09`, SpO₂ `0x0B`, HRV `0x10`, Temp `0x16`, Stress `0x19`, Sleep `0x0E`, Shutter/Gesture `0x21` / `0x17`).
- `app/src/main/java/com/vringpulse/app/MainActivity.kt` — Runtime BLE permissions, WebView host, `AndroidBle` JavaScript bridge, and native Android Share Sheet CSV/JSON export.
- `app/src/main/assets/www/index.html` — Complete VRing Pulse UI automatically wired to `window.AndroidBle`.
