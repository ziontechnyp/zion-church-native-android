# Zion — separate native Android User and Admin apps

The Zion Android platform is delivered as **two independent native applications** built with Kotlin and Jetpack Compose. They have separate launchers, app labels, Android application IDs, app data and APK/AAB outputs. They are not two modes inside one app.

## Platform architecture

- **Android User app:** member-facing Zion experience.
- **Android Admin app:** separate administrator application with its own sign-in and protected Admin screens.
- **iOS:** website-only access for User and Admin; no native iOS app is included.
- **Shared backend:** both Android apps connect to the same Cloudflare Worker API and D1 database. No duplicate Admin database or content store is introduced.

Main platform repository: https://github.com/ziontechnyp/church-management-platform  
API: https://church-management-platform-api.zion-church-admin.workers.dev

## Zion User app

Application ID: `com.ziontechnyp.churchplatform`

The User app includes home and church selection, Others audience, songs, encouragement, media and group library, daily verses, Bible reader, events, multi-question quizzes, prayer requests, member profiles, UPI donation handoff, saved items, local event reminders and Firebase Cloud Messaging notifications.

The User app keeps its existing Firebase Android identity and automatic FCM registration. It has its own adaptive launcher icon. Notification taps open the relevant User content section. Offline Bible access is limited to translations marked for offline use; do not package copyrighted translations without the required licence.

## Zion Admin app

Application ID: `com.ziontechnyp.churchadmin`

Install and open **Zion Admin** separately from Zion User. Sign in with an existing Admin account. Admin and member sessions remain distinct and are stored in each app's private encrypted preferences.

The Admin client uses the same protected server routes as the web Admin and respects Main Admin and Small Admin assignments. Current native modules include:

- Main Admin overview and church selection
- Church records and member profiles
- Attendance sessions and per-member marking
- Events, songs, encouragement, daily verses, quizzes, groups and media
- Prayer request review and status updates
- Finance entries and event/general balance summaries
- Notification history, general notification composer (Church / All users / Others), and published-content notification actions
- Access, transfer and notification approvals
- Small Admin creation from an existing member, church/module assignment editing, and account activation/deactivation

The Admin app is built without the User app's member navigation or screens and has a distinct shield-style adaptive launcher icon. Server-side permission checks remain authoritative.

## Build two testing APKs

1. Open the repository's Actions tab.
2. Select **Build Zion User and Admin Android APKs**.
3. Open the latest successful run for the latest split-app commit.
4. Download the two separate artifacts: `zion-user-debug-apk` and `zion-admin-debug-apk`.

The workflow builds both app modules independently. Debug APKs are for testing only, not production releases.

## Production release

See `PLAY_STORE_RELEASE.md` for the two independent Play Store release workflows. **Release Zion User Android App** builds only the User AAB; **Release Zion Admin Android App** builds only the Admin AAB. CI also assembles both release bundles without production signing as a compilation check. Their artifacts are `zion-user-play-store-aab` and `zion-admin-play-store-aab`. Each AAB is uploaded to its own Play Console app listing. The workflows do not automatically publish either app.

Before Play submission, test each app on physical devices, configure signing and separate Play Console listings, verify the User app's notifications, payment handoff and media providers, complete privacy/data-safety declarations, and replace all publisher/contact placeholders.

Never commit keystore files, signing passwords, Firebase service-account private keys, Admin passwords, or real member/financial data to this repository.
