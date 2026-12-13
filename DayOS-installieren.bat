@echo off
setlocal
title DayOS bauen und aufs Tablet installieren
cd /d "%~dp0"
set "LOG=%~dp0install-log.txt"
echo DayOS Installation %date% %time% > "%LOG%"

rem --- Java 17 oder 21 finden (Java 25 ist fuer den Android-Build zu neu) ---
set "JAVA_HOME="
for /d %%D in ("%USERPROFILE%\.jdks\*17*") do if exist "%%D\bin\java.exe" set "JAVA_HOME=%%D"
for /d %%D in ("%USERPROFILE%\.jdks\*21*") do if exist "%%D\bin\java.exe" set "JAVA_HOME=%%D"
if not defined JAVA_HOME for /d %%D in ("%ProgramFiles%\Java\jdk-21*" "%ProgramFiles%\Java\jdk-17*" "%ProgramFiles%\Eclipse Adoptium\jdk-21*" "%ProgramFiles%\Eclipse Adoptium\jdk-17*" "%ProgramFiles%\Microsoft\jdk-21*" "%ProgramFiles%\Microsoft\jdk-17*") do if exist "%%D\bin\java.exe" set "JAVA_HOME=%%D"
if not defined JAVA_HOME if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
echo JAVA_HOME=%JAVA_HOME% >> "%LOG%"
if not defined JAVA_HOME (echo FEHLER: kein Java gefunden >> "%LOG%" & echo Kein Java gefunden. & goto :ende)

rem --- Android SDK finden ---
set "SDK=%ANDROID_HOME%"
if not defined SDK set "SDK=%LOCALAPPDATA%\Android\Sdk"
if not exist "%SDK%\platform-tools\adb.exe" (echo FEHLER: Android SDK nicht gefunden: %SDK% >> "%LOG%" & echo Android SDK nicht gefunden. & goto :ende)
echo SDK=%SDK% >> "%LOG%"
set "SDKF=%SDK:\=/%"
> local.properties echo sdk.dir=%SDKF%
set "ADB=%SDK%\platform-tools\adb.exe"

rem --- Bauen ---
echo [1/6] Baue DayOS ...
call gradlew.bat assembleTabletDebug --no-daemon >> "%LOG%" 2>&1
if errorlevel 1 (echo FEHLER: Build fehlgeschlagen >> "%LOG%" & echo Build fehlgeschlagen - siehe install-log.txt & goto :ende)
echo BUILD OK >> "%LOG%"

rem --- Tablet ---
echo [2/6] Warte auf Tablet (USB-Kabel dran, Tablet entsperrt) ...
echo Warte auf Tablet >> "%LOG%"
"%ADB%" wait-for-device
echo [3/6] Installiere DayOS ...
"%ADB%" install -r -d -t "app\build\outputs\apk\tablet\debug\app-tablet-debug.apk" >> "%LOG%" 2>&1
if errorlevel 1 (
  echo Neuer Signatur-Schluessel: alte Version wird einmalig ersetzt ... >> "%LOG%"
  echo Neuer Schluessel - alte DayOS-Version wird einmalig ersetzt ...
  "%ADB%" uninstall com.dayplayer.dayos >> "%LOG%" 2>&1
  "%ADB%" install -r -d -t "app\build\outputs\apk\tablet\debug\app-tablet-debug.apk" >> "%LOG%" 2>&1
)
if errorlevel 1 (echo FEHLER: Installation fehlgeschlagen >> "%LOG%" & goto :ende)
"%ADB%" shell appops set com.dayplayer.dayos REQUEST_INSTALL_PACKAGES allow >> "%LOG%" 2>&1
echo INSTALL OK >> "%LOG%"
"%ADB%" shell cmd package set-home-activity com.dayplayer.dayos/.HomeActivity >> "%LOG%" 2>&1

rem --- Rechte fuer Helligkeit und Abendmodus (Nachtlicht) ---
"%ADB%" shell appops set com.dayplayer.dayos WRITE_SETTINGS allow >> "%LOG%" 2>&1
"%ADB%" shell pm grant com.dayplayer.dayos android.permission.WRITE_SECURE_SETTINGS >> "%LOG%" 2>&1
rem --- Home/Zurueck-Leiste unten statt rechts: Tablet-Darstellung (zuruecksetzen: adb shell wm density reset) ---
"%ADB%" shell wm density 160 >> "%LOG%" 2>&1

rem --- Systemmodus: DayOS wird Geraete-Besitzer (fester Startbildschirm, nicht deinstallierbar) ---
echo Systemmodus: >> "%LOG%"
"%ADB%" shell dpm set-device-owner com.dayplayer.dayos/.AdminReceiver >> "%LOG%" 2>&1
"%ADB%" shell am force-stop com.dayplayer.dayos

rem --- Andere Apps entfernen (fuer diesen Nutzer; mit Apps-zurueckholen.bat wiederherstellbar) ---
echo Entferne andere Apps ...
echo Apps entfernen: >> "%LOG%"
for %%P in (com.google.android.apps.mapslite com.google.android.apps.navlite com.google.android.gm.lite com.google.android.apps.tachyon com.google.android.apps.searchlite com.google.android.apps.assistant com.google.android.apps.photosgo com.google.android.apps.youtube.kids com.google.android.apps.youtube.music com.google.android.videos com.google.android.apps.books com.google.android.calendar com.google.android.contacts com.google.android.apps.wellbeing com.google.android.apps.nbu.files com.google.android.marvin.talkback com.google.android.feedback com.google.android.printservice.recommendation com.google.android.gms.location.history com.google.android.apps.restore com.android.chrome com.android.fmradio com.android.soundrecorder com.android.calculator2 com.android.deskclock com.android.egg com.android.bips com.android.dreams.basic com.android.dreams.phototable) do (
  "%ADB%" shell pm uninstall -k --user 0 %%P >> "%LOG%" 2>&1
)
"%ADB%" shell pm uninstall com.microsoft.teams >> "%LOG%" 2>&1
rem --- Diese Apps bleiben / kommen zurueck: Play Store, Kamera, Galerie ---
for %%P in (com.android.vending com.android.camera2 com.android.gallery3d) do (
  "%ADB%" shell cmd package install-existing %%P >> "%LOG%" 2>&1
)

rem --- Korrektur: Zeitzone Berlin ---
echo [4/6] Stelle Zeitzone auf Berlin ...
"%ADB%" shell settings put global auto_time_zone 0 >> "%LOG%" 2>&1
"%ADB%" shell service call alarm 3 s16 Europe/Berlin >> "%LOG%" 2>&1
echo Zeitzone jetzt: >> "%LOG%"
"%ADB%" shell getprop persist.sys.timezone >> "%LOG%" 2>&1
"%ADB%" shell date >> "%LOG%" 2>&1

rem --- Konsole: Lemuroid (Open Source, 32-Bit, laedt Emulatoren selbst) ---
echo [5/6] Konsole einrichten ...
"%ADB%" shell pm list packages com.swordfish.lemuroid | find "lemuroid" >nul
if errorlevel 1 (
  echo Lade Lemuroid von F-Droid ... >> "%LOG%"
  curl -L --fail -o "%TEMP%\lemuroid.apk" https://f-droid.org/repo/com.swordfish.lemuroid_252.apk >> "%LOG%" 2>&1
  "%ADB%" install -r "%TEMP%\lemuroid.apk" >> "%LOG%" 2>&1
  del "%TEMP%\lemuroid.apk" >nul 2>&1
) else (
  echo Lemuroid schon installiert >> "%LOG%"
)
"%ADB%" shell mkdir -p /sdcard/Spiele/GBA /sdcard/Spiele/GB /sdcard/Spiele/SNES /sdcard/Spiele/NES /sdcard/Spiele/PS1 /sdcard/Spiele/MegaDrive >> "%LOG%" 2>&1
if exist "%~dp0Spiele" (
  echo Kopiere Spiele aus dem Ordner Spiele ... >> "%LOG%"
  "%ADB%" push "%~dp0Spiele\." /sdcard/Spiele/ >> "%LOG%" 2>&1
)

rem --- Starten + Test-Bildschirmfotos ---
"%ADB%" shell input keyevent KEYCODE_HOME
timeout /t 5 /nobreak >nul
"%ADB%" shell screencap -p /sdcard/Download/dayos-home.png
"%ADB%" pull /sdcard/Download/dayos-home.png "%~dp0screen-home.png" >> "%LOG%" 2>&1
"%ADB%" shell am start -n com.dayplayer.dayos/.TradingActivity >> "%LOG%" 2>&1
timeout /t 20 /nobreak >nul
"%ADB%" shell screencap -p /sdcard/Download/dayos-trading.png
"%ADB%" pull /sdcard/Download/dayos-trading.png "%~dp0screen-trading.png" >> "%LOG%" 2>&1
"%ADB%" shell am start -n com.dayplayer.dayos/.MultiChartActivity >> "%LOG%" 2>&1
timeout /t 25 /nobreak >nul
"%ADB%" shell screencap -p /sdcard/Download/dayos-multi.png
"%ADB%" pull /sdcard/Download/dayos-multi.png "%~dp0screen-multi.png" >> "%LOG%" 2>&1
"%ADB%" shell am start -n com.dayplayer.dayos/.MarketActivity >> "%LOG%" 2>&1
timeout /t 20 /nobreak >nul
"%ADB%" shell screencap -p /sdcard/Download/dayos-market.png
"%ADB%" pull /sdcard/Download/dayos-market.png "%~dp0screen-market.png" >> "%LOG%" 2>&1
"%ADB%" shell am start -n com.dayplayer.dayos/.SplitActivity >> "%LOG%" 2>&1
timeout /t 25 /nobreak >nul
"%ADB%" shell screencap -p /sdcard/Download/dayos-split.png
"%ADB%" pull /sdcard/Download/dayos-split.png "%~dp0screen-split.png" >> "%LOG%" 2>&1
"%ADB%" shell rm /sdcard/Download/dayos-split.png
"%ADB%" shell rm /sdcard/Download/dayos-home.png /sdcard/Download/dayos-trading.png /sdcard/Download/dayos-multi.png /sdcard/Download/dayos-market.png
"%ADB%" shell pm list packages com.swordfish.lemuroid >> "%LOG%" 2>&1
rem --- Absturzprotokoll abholen (falls vorhanden) ---
"%ADB%" exec-out run-as com.dayplayer.dayos cat files/crash.txt > "%~dp0crash.txt" 2>nul
"%ADB%" exec-out run-as com.dayplayer.dayos cat files/crash-alt.txt >> "%~dp0crash.txt" 2>nul
echo FERTIG >> "%LOG%"
echo Fertig.

:ende
echo ENDE >> "%LOG%"
timeout /t 8 >nul
