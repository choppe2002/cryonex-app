# CryonexApp — Project Handoff

## 1. Repository & Workspace
- **Local Workspace:** `c:\Users\Administrator\Desktop\google\CryonexApp`
- **GitHub Repository:** `https://github.com/choppe2002/cryonex-app`
- **Build Environment:** No local Android Studio / NDK / Gradle installed on this Windows PC. APKs are built via GitHub Actions (`.github/workflows/build.yml`) on `git push`.
- **ADB Path:** `C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe`

## 2. Project Structure
- `app/src/main/java/com/main/MainActivity.java` — Main launcher activity, environment/permission checks, overlay start/stop controls.
- `app/src/main/java/com/main/Overlay.java` — Overlay service lifecycle and window management.
- `app/src/main/java/com/main/FloatLogo.java` — Floating Dark + White/Silver menu UI (`Visual`, `Aimbot`, `Colors`, `Items`, `Vehicles`, `Perf`, `UI` tabs), Foreground Service (`START_STICKY`), `FLAG_NOT_TOUCH_MODAL`.
- `app/src/main/java/com/main/CryonexConfig.java` — Persistent `SharedPreferences` configuration store.
- `app/src/main/java/com/esp/ESPView.java` — Pure-Java double-buffered Canvas overlay renderer (HUD, FPS counter, customizable colors, Demo Test Mode).
- `daemon/` — Native C++20 background service (`Main.cpp`, `Protocol.h`, `Math.h`, `Offsets.h`) compiled via Android NDK in CI.
- `.github/workflows/build.yml` — Compiles native binaries with Android NDK and builds `Cryonex.apk` with Gradle.

## 3. Build & Deploy Workflow
1. Make edits inside `c:\Users\Administrator\Desktop\google\CryonexApp`.
2. Push changes to GitHub to trigger the CI build:
   ```powershell
   cd c:\Users\Administrator\Desktop\google\CryonexApp
   git status
   git add .
   git commit -m "Describe changes"
   git push
   ```
3. Download the built `Cryonex.apk` artifact from GitHub Actions.
4. Install on connected Android device via ADB:
   ```powershell
   & "C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe" install -r path\to\Cryonex.apk
   ```

## 4. Environment Notes (Verified via ADB)
- Connected Android device has `/dev/uinput` (`crw-rw---- 1 uhid uhid`) and touchscreen `/dev/input/event4` (`NVTCapacitiveTouchScreen`, `1080x2400`).
- Local workspace cleanup completed: `cryonex-files`, `Cryonex.apk.zip`, `Omega64bit.apk`, and `Omega_64bit_V2_4_1.apk` were removed from `c:\Users\Administrator\Desktop\google`.

## 5. Next Potential App/UI Tasks
- UI/UX refinements for `FloatLogo.java` (menu responsiveness, themes, layout polish).
- Static visual utilities (e.g., customizable static center crosshair, FPS/performance HUD).
- Multi-ABI packaging (`x86_64` support in `.github/workflows/build.yml` and `app/build.gradle`) for Android emulator compatibility.
