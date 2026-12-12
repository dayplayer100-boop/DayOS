@echo off
rem DayOS: Bildschirm, Version und Fehlerprotokoll vom Tablet holen (fuer Claude)
cd /d "%~dp0"
set "SDK=%LOCALAPPDATA%\Android\Sdk"
set "ADB=%SDK%\platform-tools\adb.exe"
set "OUT=%~dp0fehler"
if not exist "%OUT%" mkdir "%OUT%"
echo Warte auf Tablet ...
"%ADB%" wait-for-device
"%ADB%" shell screencap -p /sdcard/Download/dayos-fehler.png
"%ADB%" pull /sdcard/Download/dayos-fehler.png "%OUT%\bildschirm.png"
"%ADB%" shell dumpsys package com.dayplayer.dayos | findstr /i "versionCode versionName" > "%OUT%\version.txt" 2>&1
"%ADB%" shell run-as com.dayplayer.dayos cat files/crash.txt > "%OUT%\crash.txt" 2>&1
"%ADB%" shell run-as com.dayplayer.dayos cat files/crash-alt.txt > "%OUT%\crash-alt.txt" 2>&1
"%ADB%" logcat -d -v time -t 3000 > "%OUT%\logcat.txt" 2>&1
"%ADB%" shell dumpsys window | findstr /i "mCurrentFocus mFocusedApp" > "%OUT%\fenster.txt" 2>&1
echo.
echo FERTIG - Claude kann jetzt den Ordner "fehler" lesen.
timeout /t 4 >nul
