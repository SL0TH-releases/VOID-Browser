# VOID Browser for Android

This is a separate native Android app, not an Electron build. It uses Android
System WebView for Chromium-based web rendering.

## Current mobile features

- Search or enter a website address
- Multiple tabs with a tab switcher
- Bookmarks and recent history saved on the device
- Downloads saved to the phone's Downloads folder
- Optional desktop-site mode
- Share pages with other Android apps
- Dark VOID styling with a lightweight native interface

Desktop features such as draggable split-screen tabs, animated new-tab
wallpapers, and the desktop music panel are not included in this first mobile
version.

## Get an APK from GitHub

After the `android/` folder and `.github/workflows/build-android.yml` are on the
repository's `main` branch:

1. Open the repository's **Actions** tab.
2. Choose **Build Android app** and click **Run workflow**.
3. When the run finishes, download the **VOID-Browser-Android** artifact.
4. Extract the ZIP and install `app-debug.apk` on the Android phone.

This debug APK is suitable for testing and direct sharing. Publishing through
Google Play requires a separately signed release build.
