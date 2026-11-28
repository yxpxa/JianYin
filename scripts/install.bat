@echo off
rem ============================================================
rem  Install release\jianyin-v<version>.apk to the phone via adb
rem  Usage: scripts\install.bat
rem  Phone: enable Developer options + USB debugging, connect USB
rem ============================================================
setlocal

set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if defined ANDROID_HOME if exist "%ANDROID_HOME%\platform-tools\adb.exe" set "ADB=%ANDROID_HOME%\platform-tools\adb.exe"
if not exist "%ADB%" (
    echo [ERROR] adb.exe not found: %ADB%
    echo Android Studio: Tools - SDK Manager - SDK Tools - install "Android SDK Platform-Tools"
    goto :end
)

for /f "usebackq tokens=1,* delims==" %%a in ("%~dp0..\version.properties") do (
    if "%%a"=="VERSION_NAME" set "VERSION_NAME=%%b"
)
set "APK=%~dp0..\release\jianyin-v%VERSION_NAME%.apk"
if not exist "%APK%" (
    echo [ERROR] APK not found: %APK%
    echo Build it first: double Ctrl in Android Studio, run: gradle exportReleaseApk
    goto :end
)

echo Devices:
"%ADB%" devices
echo Installing %APK% ...
"%ADB%" install -r "%APK%"
if errorlevel 1 (
    echo [FAILED] Check the phone screen: allow USB debugging / confirm install.
) else (
    echo [OK] Installed jianyin v%VERSION_NAME%
)

:end
pause
