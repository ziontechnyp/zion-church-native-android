# Zion Church — Native Android app

The Android application is built with Kotlin and Jetpack Compose (not a WebView wrapper).
It connects to the Zion Church Cloudflare API and Firebase Cloud Messaging.

## Current native app features

- Native Home screen with church selection.
- Church-specific published Songs, Encouragement/Quotes and Events.
- Opens published song audio/video links with the device's installed media apps.
- Notification permission requested through Android's system dialog on first launch.
- Firebase push-token registration for the selected church.
- Settings screen for church selection and Android notification settings.
- Notification taps return to the Zion app.

## Build a testing APK

1. Open the repository's **Actions** tab.
2. Select **Build Zion Church Android APK**.
3. Open the latest successful run.
4. Download the `zion-church-debug-apk` artifact and extract the APK.

The workflow installs JDK 17 and Android SDK API 36 and runs `assembleDebug`.
No Android Studio installation is required.

**Important:** this is a debug/testing APK, not a Play Store release. A production release still needs a protected signing key, release build configuration, privacy/data-safety review, Play Console setup and device testing.

## Package identity

Android application ID: `com.ziontechnyp.churchplatform`.

## Backend

The app uses the public API hosted at:
`https://church-management-platform-api.zion-church-admin.workers.dev`

Published content is returned by `/api/public/content`; active churches are returned by `/api/public/churches`. Push registration uses `/api/push/register`.

Do not commit service-account private keys, admin passwords or other secrets to this repository.
