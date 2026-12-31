# Zion Church — Native Android app

This repository builds the Zion user app natively with Kotlin and Jetpack Compose. It is not a WebView wrapper.

## User app areas

- **Home:** shortcuts to church content and community functions.
- **Church library:** songs, encouragement, audiobooks, videos and groups.
- **Daily Bible:** published daily verses with Bible references and sharing/saving.
- **Events:** church events, details, media links and local reminders.
- **Quizzes:** published church quiz activities with server-side answer checking.
- **Prayer:** submit a prayer request to the selected church; private is selected by default.
- **Church directory:** select a church and open map directions.
- **Saved:** save and reopen published items on this device.
- **More / About:** church selection and links to secondary app areas.

## App behavior

- Child areas return to their parent navigation on Android Back.
- On Home, Back once shows “Press back again to exit”; a second Back within two seconds exits.
- Published content previously loaded is cached for offline viewing.
- Android notification permission is requested automatically on an eligible first launch. Push token registration happens in the background. There is no in-app notification settings or enable-notifications screen.
- Notification taps can open their target app section.
- Event reminders are scheduled locally for approximately 30 minutes before the selected event.

## Backend requirements

The expanded user app uses the public API branch in the separate `ziontechnyp/church-management-platform` repository:
- `feature/native-user-platform-services`
- Draft backend PR: https://github.com/ziontechnyp/church-management-platform/pull/1
- D1 migration: `worker/migrations/0007_native_user_platform.sql`

Before the new Bible, quiz, audiobook/video and prayer-request endpoints are available in production, the backend PR must be reviewed/merged, migration 0007 applied once, and the updated Worker deployed. Do not apply the migration twice.

Existing public songs, encouragement and events continue to use the current API. Public user app screens do not expose private member records or attendance.

## Build a testing APK

1. Open this repository's **Actions** tab.
2. Select **Build Zion Church Android APK**.
3. Open the latest successful run for the latest feature-branch commit.
4. Download the `zion-church-debug-apk` artifact and extract the APK.

The workflow installs JDK 17 and Android SDK API 36 and runs `assembleDebug`.

**Important:** this is a debug/testing APK, not a Play Store release. A production release still needs release signing, protected signing-key storage, privacy/data-safety review, Play Console setup and real-device testing.

## Package identity

Android application ID: `com.ziontechnyp.churchplatform`.

Do not commit service-account private keys, admin passwords or other secrets to this repository.
