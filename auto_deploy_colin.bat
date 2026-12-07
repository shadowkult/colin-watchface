@echo off
title COLIN WEARABLE CYBER-DECK // ONE-CLICK DEPLOYER v2.0
color 0a
cls
echo ======================================================================
echo    COLIN WEARABLE CYBER-DECK // AUTOMATED DEPLOYER v2.0
echo    Hardware Target : Samsung Galaxy Watch 6 (192.168.1.185:5555)
echo    Two-Way Messaging // Speech-to-Text // LRA Haptic Actuator
echo ======================================================================
echo.

set WATCH_IP=192.168.1.185
set WATCH_PORT=5555
set APK_FILE=

:: Locate compiled APK
if exist "app-debug.apk" (
    set APK_FILE=app-debug.apk
) else if exist "app\build\outputs\apk\debug\app-debug.apk" (
    set APK_FILE=app\build\outputs\apk\debug\app-debug.apk
) else if exist "..\app-debug.apk" (
    set APK_FILE=..\app-debug.apk
) else if exist "C:\sprawlstaging\app-debug.apk" (
    set APK_FILE=C:\sprawlstaging\app-debug.apk
) else if exist "%USERPROFILE%\Downloads\app-debug.apk" (
    set APK_FILE=%USERPROFILE%\Downloads\app-debug.apk
)

if "%APK_FILE%"=="" (
    echo [!] ERROR: app-debug.apk not found!
    echo.
    echo Please push this folder to your GitHub repo (The-Sprawl-Council/colin-kiosk).
    echo GitHub Actions will build it in ~45 seconds.
    echo Then download app-debug.apk into this folder or C:\sprawlstaging\.
    echo.
    pause
    exit /b 1
)

echo [*] Target APK Located: %APK_FILE%
echo [*] Connecting to Colin over Wi-Fi ADB (%WATCH_IP%:%WATCH_PORT%)...
adb connect %WATCH_IP%:%WATCH_PORT%

echo [*] Installing Colin Kiosk Terminal v2 to watch...
adb -s %WATCH_IP%:%WATCH_PORT% install -r "%APK_FILE%"

if %errorlevel% neq 0 (
    echo [!] Sideload failed. Retrying without cache...
    adb -s %WATCH_IP%:%WATCH_PORT% install -r -d "%APK_FILE%"
)

echo [*] Launching Colin Terminal on your wrist...
adb -s %WATCH_IP%:%WATCH_PORT% shell am start -n com.sprawl.colin.terminal/.ColinTerminalActivity

echo.
echo ======================================================================
echo   [✓] COLIN TERMINAL v2 ONLINE ON YOUR WRIST!
echo   • Tap screen to test tactile macros or dictate messages.
echo   • Long-press header if you ever need to re-point the Rig LAN IP.
echo   • You can now turn Wireless Debugging OFF on the watch.
echo ======================================================================
echo.
pause
