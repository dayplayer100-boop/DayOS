@echo off
setlocal
title Entfernte Apps zurueckholen
set "SDK=%ANDROID_HOME%"
if not defined SDK set "SDK=%LOCALAPPDATA%\Android\Sdk"
set "ADB=%SDK%\platform-tools\adb.exe"
echo Warte auf Tablet ...
"%ADB%" wait-for-device
for %%P in (com.google.android.apps.mapslite com.google.android.apps.navlite com.google.android.gm.lite com.google.android.apps.tachyon com.google.android.apps.searchlite com.google.android.apps.assistant com.google.android.apps.photosgo com.google.android.apps.youtube.kids com.google.android.apps.youtube.music com.google.android.videos com.google.android.apps.books com.google.android.calendar com.google.android.contacts com.google.android.apps.wellbeing com.google.android.apps.nbu.files com.google.android.marvin.talkback com.google.android.feedback com.google.android.printservice.recommendation com.google.android.gms.location.history com.google.android.apps.restore com.android.chrome com.android.fmradio com.android.soundrecorder com.android.calculator2 com.android.deskclock com.android.gallery3d com.android.camera2 com.android.egg com.android.bips com.android.dreams.basic com.android.dreams.phototable) do (
  echo %%P
  "%ADB%" shell cmd package install-existing %%P
)
echo Fertig. Microsoft Teams muesste neu aus dem Play Store geladen werden.
timeout /t 10 >nul
