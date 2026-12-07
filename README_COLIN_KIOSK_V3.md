# COLIN KIOSK WATCH FACE (v3.0 SOTA)
===============================================================================
Standalone Ambient AMOLED Watch Face & Two-Way Comms Surface for Galaxy Watch 6
Bypasses Android Notification Tray // Direct Phosphor CRT Monospace Surface
===============================================================================

## Architecture Overview
- **Kiosk Home App (`category.HOME` & `category.DEFAULT`)**: Replaces standard Samsung One UI watch faces. Boots automatically when raising wrist or tapping Home.
- **True Black AMOLED Canvas (`#000000`)**: Unlit pixels draw 0.0 mA to preserve battery.
- **Top Glanceable Arc**: 24h Clock, Battery %, and Live HTTP Socket Beacon (`● 8765 LINK: HOT`).
- **Autonomic Telemetry Strip**: Continuous 25 Hz BioActive PPG Heart Rate and RMSSD.
- **Dedicated Transmission Box**: Receives dispatches from DreddVictus (`wrist_link.py:8765`). 
  - On incoming transmission: fires distinctive double LRA motor pulse.
  - Tapping the box opens the **Full-Screen Monospace Reader** with zero boilerplate.
- **Tactile Comms Targets**:
  - `[ 🎙 DICTATE ]`: Offline voice transcription sending audio text straight to the Council.
  - `[ 💬 MACROS ]`: One-touch tactical macro picker (`[ACK]`, `[ALERT]`, `[CMD]`, `[BIO]`, `[PULSE]`).

---

## 3-Step Cloud Build & Deploy Pipeline (No Local Android Studio Needed)

### Step 1: Upload to GitHub
1. Create a new empty repository on GitHub (e.g. `colin-watchface`).
2. Extract `colin_kiosk_v3.zip` on your computer.
3. Push or drag-and-drop all files (including the `.github` folder) into your repository and commit to `main`.

### Step 2: Download the Compiled APK
1. GitHub Actions will automatically detect the push and run the build workflow.
2. In ~45 seconds, open the **Actions** tab on GitHub, click the completed run, and download **`colin-watchface-apk.zip`**.
3. Extract `app-debug.apk` and place it in `C:\sprawlstaging\`.

### Step 3: 1-Click Wi-Fi Sideload
1. On your Galaxy Watch 6:
   - Ensure Developer Options & Wireless Debugging are enabled on `192.168.1.185:5555`.
2. Double-click **`auto_deploy_colin.bat`** in `C:\sprawlstaging\`.
3. The script will automatically connect over Wi-Fi, install the APK, grant sensor permissions, and boot the Colin Watch Face onto your screen!

### Step 4: Set as Default Watch Face
- On the watch, go to: **Settings → Apps → Default apps → Home app**
- Select **Colin Watch Face**.
- Colin is now your permanent, sovereign wrist display!
