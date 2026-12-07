#!/usr/bin/env bash
# COLIN WEARABLE CYBER-DECK // AUTOMATED DEPLOYER v2.0 (LINUX/WSL2)
set -e

WATCH_IP="192.168.1.185"
WATCH_PORT="5555"

echo "======================================================================"
echo "   COLIN WEARABLE CYBER-DECK // AUTOMATED DEPLOYER v2.0"
echo "   Hardware Target: Samsung Galaxy Watch 6 ($WATCH_IP:$WATCH_PORT)"
echo "======================================================================"

APK_PATH=""
for p in "app-debug.apk" "app/build/outputs/apk/debug/app-debug.apk" "/mnt/c/sprawlstaging/app-debug.apk" "/mnt/c/Users/$USER/Downloads/app-debug.apk"; do
    if [ -f "$p" ]; then
        APK_PATH="$p"
        break
    fi
done

if [ -z "$APK_PATH" ]; then
    echo "[!] app-debug.apk not found. Build via GitHub Actions first."
    exit 1
fi

echo "[*] APK Located: $APK_PATH"
echo "[*] Connecting to Colin..."
adb connect "$WATCH_IP:$WATCH_PORT"

echo "[*] Sideloading..."
adb -s "$WATCH_IP:$WATCH_PORT" install -r "$APK_PATH"

echo "[*] Launching Terminal Activity on watch..."
adb -s "$WATCH_IP:$WATCH_PORT" shell am start -n com.sprawl.colin.terminal/.ColinTerminalActivity

echo "[✓] Colin Terminal v2 online."
