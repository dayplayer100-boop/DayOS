@echo off
rem DayOS: neueste Version von GitHub laden und per Kabel installieren (ohne Bauen)
cd /d "%~dp0"
set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
set "APK=%~dp0DayOS-neu.apk"
echo Lade neueste DayOS-Version von GitHub ...
if exist "%APK%" del "%APK%"
curl.exe -L -s -o "%APK%" https://github.com/dayplayer100-boop/DayOS/releases/latest/download/DayOS.apk
if not exist "%APK%" (echo FEHLER: Download fehlgeschlagen & pause & exit /b)
echo Warte auf Tablet ...
"%ADB%" wait-for-device
echo Installiere ...
"%ADB%" install -r "%APK%"
"%ADB%" shell appops set com.dayplayer.dayos REQUEST_INSTALL_PACKAGES allow
"%ADB%" shell am force-stop com.dayplayer.dayos
"%ADB%" shell am start -n com.dayplayer.dayos/.HomeActivity
"%ADB%" shell dumpsys package com.dayplayer.dayos | findstr /i "versionName"
echo.
echo FERTIG
pause
