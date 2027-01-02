# Zion Church — native Android User and Admin app

This is the native Android client for the Zion multi-church platform. The app is written in Kotlin and Jetpack Compose. Its User and Admin experiences are native screens; the Admin panel is not a web page inside a WebView.

## Required platform architecture

- **Android:** one native application with both User and Admin experiences.
- **iOS:** website-only access through Safari for User and Admin.
- **Shared data:** all clients connect to the same Cloudflare Worker API and D1 database. Do not introduce a second Admin database or separate content store.

The main platform repository is https://github.com/ziontechnyp/church-management-platform. The current API is https://church-management-platform-api.zion-church-admin.workers.dev.

## Native User experience

- Home, church selection and Others audience
- Songs, encouragement, media and group library
- Daily verses and Bible reader
- Events, quizzes and prayer requests
- Member profile and sign-in
- UPI donation handoff to installed payment apps
- Saved items, local event reminders and FCM notification routing

The Bible reader downloads only translations marked as permitted for offline use. Do not package or distribute copyrighted translations without the required licence.

## Native Admin experience

Open **More → Administrator panel** in the Android app and sign in with an existing Admin account. Admin and member sessions are separate.

The Admin client uses the same protected server routes as the web Admin and respects Main Admin and Small Admin role assignments. Current native sections include:

- Main Admin overview and church selection
- Church records and member profiles
- Attendance sessions and per-member marking
- Events, songs, encouragement, daily verses, quizzes, groups and media
- Prayer request review and status updates
- Finance entries and event/general balance summaries
- Notification history, general push composer (Church / All users / Others) and published-content notification actions
- Access, transfer and notification approvals
- Create Small Admin access from an existing member and edit church/module assignments
- Small Admin account activation/deactivation
- Admin and member session tokens stored with AndroidX EncryptedSharedPreferences; Android app data backup is disabled

Server-side permission checks remain authoritative. Hiding a screen in Android is not treated as security.

## App behavior

- Android Back navigates to the parent screen; Home uses a double-Back exit confirmation.
- Previously loaded public content is cached for offline reading where supported.
- FCM registration is automatic after the user chooses a church or Others audience.
- Notification taps navigate to their target content section.
- Event reminders are scheduled locally for approximately 30 minutes before the event.

## Build a testing APK

1. Open the repository's Actions tab.
2. Select **Build Zion Church Android APK**.
3. Open the latest successful run for the latest main commit.
4. Download and extract the zion-church-debug-apk artifact.

The workflow uses JDK 17 and Android SDK API 36 and runs assembleDebug. A debug APK is for testing only, not a production release.

## Production release

See PLAY_STORE_RELEASE.md for upload-keystore creation, protected GitHub Actions secrets and the signed AAB workflow. The workflow builds an AAB; it does not publish to Google Play.

Before Play submission, test on physical devices, configure signing and Play Console, verify notifications, payment handoff and media providers, complete privacy/data-safety declarations, and replace all publisher/contact placeholders.

## Package identity

Android application ID: com.ziontechnyp.churchplatform.

Never commit keystore files, signing passwords, Firebase service-account private keys, admin passwords or real member/financial data to this repository.
