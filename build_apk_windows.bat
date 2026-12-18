@echo off
setlocal
cd /d "%~dp0"
echo =====================================
echo BiFo Android Native APK Builder
 echo This is a native Android app, NOT PWA.
echo =====================================
where gradle >nul 2>&1
if errorlevel 1 (
    echo.
    echo [MISSING] Gradle not in PATH.
    echo Open this folder in Android Studio and choose:
    echo   Build ^> Build App Bundle(s) / APK(s) ^> Build APK(s)
    echo OR run the bundled GitHub Actions workflow to build online.
    echo Build instructions: README_繁體中文.md
    pause
    exit /b 1
)
call gradle :app:assembleDebug --no-daemon
if errorlevel 1 (
    echo [ERROR] APK build failed. Check installed Android SDK platform 35.
    pause
    exit /b 1
)
echo.
echo [SUCCESS] app\build\outputs\apk\debug\app-debug.apk
pause
