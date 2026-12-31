# Zion Church — Native Android app

This project builds a native Android user app using Kotlin and Jetpack Compose (not a WebView wrapper).

## Available app features

- Home screen and church selection; the selected church is remembered on the device.
- Church-specific published Songs, Encouragement/Quotes and Events.
- Search and refresh for published content.
- Previously loaded public content is cached on the device for offline viewing.
- Save, open, share and remove content in a private on-device Saved Library.
- Song lyrics with audio and video links opened using supported apps on the device.
- Local event reminders scheduled for about 30 minutes before event start; reminders can be cancelled.
- Firebase Cloud Messaging, first-launch Android notification permission and church-specific device registration.
- Notification taps route to the matching app section.
- Android Back navigation returns from a section to Home; at Home, press Back once for an exit prompt and again within two seconds to close.

## Backend boundary

The app currently connects to the public Cloudflare API for active churches, published songs, encouragement and events, plus Firebase push-token registration.

The current backend does not expose public end-user account/profile, prayer-request submission, quiz-taking, Bible verse or audiobook APIs. These must be added as dedicated, secure backend workflows before those features can be enabled in the app. Private member and attendance data is not exposed to the public app.

## Build a testing APK

1. Open the repository's **Actions** tab.
2. Select **Build Zion Church Android APK**.
3. Open the latest successful run.
4. Download the `zion-church-debug-apk` artifact and extract the APK.

The workflow installs JDK 17 and Android SDK API 36 and runs `assembleDebug`.

**Important:** this is a debug/testing APK, not a Play Store release. A production release still needs release signing, protected signing-key storage, policy/privacy review, Play Console setup and real-device testing.

## Package identity

Android application ID: `com.ziontechnyp.churchplatform`.

Do not commit service-account private keys, admin passwords or other secrets to this repository.
