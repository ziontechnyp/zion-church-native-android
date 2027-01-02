# Publish Zion User and Zion Admin as two separate Google Play apps

Zion is published as **two independent Play Store applications**, not one combined User/Admin app. Create and maintain a separate Play Console app listing for each package:

| Play Store app | Android application ID |
|---|---|
| Zion User | `com.ziontechnyp.churchplatform` |
| Zion Admin | `com.ziontechnyp.churchadmin` |

Each application has its own launcher, app data, Android package identity and App Bundle (.aab). Installing one does not install the other. A shared GitHub source repository or shared API does not combine the Play Store apps.

## 1. Configure signing

The release workflows use repository Actions secrets. Never commit keystore files, passwords, alias or Base64 keystore contents.

Create an upload key on a trusted computer:

```bash
keytool -genkeypair -v -keystore zion-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias zion-upload
```

Keep the keystore and passwords securely backed up. Convert it to Base64:

Linux/macOS:
```bash
base64 -w 0 zion-upload-key.jks > zion-upload-key.base64
```

Windows PowerShell:
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("zion-upload-key.jks")) | Set-Content -NoNewline zion-upload-key.base64
```

In GitHub → native Android repository → Settings → Secrets and variables → Actions, add:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64 content of the upload keystore |
| `ANDROID_KEYSTORE_PASSWORD` | Your keystore password |
| `ANDROID_KEY_ALIAS` | `zion-upload` (or your chosen alias) |
| `ANDROID_KEY_PASSWORD` | Your key password |

The same upload key can be registered for each Play Console app, or you can later change the workflows to use distinct User and Admin signing secrets. Do not send passwords or private keys to ChatGPT.

## 2. Build Zion User only

In GitHub Actions, run **Release Zion User Android App**. It builds only `:app:bundleRelease` and uploads the artifact `zion-user-play-store-aab`.

Alternatively, push a release tag such as `zion-user-v1.0.0`. A tag sets the app's `versionName` from the tag; manual workflow runs use an incrementing run-based version name.

Upload that AAB only to the **Zion User** Play Console listing (`com.ziontechnyp.churchplatform`).

## 3. Build Zion Admin only

In GitHub Actions, run **Release Zion Admin Android App**. It builds only `:admin-app:bundleRelease` and uploads the artifact `zion-admin-play-store-aab`.

Alternatively, push a release tag such as `zion-admin-v1.0.0`. A tag sets the app's `versionName` from the tag; manual workflow runs use an incrementing run-based version name.

Upload that AAB only to the **Zion Admin** Play Console listing (`com.ziontechnyp.churchadmin`).

Each workflow can be run independently; publishing or updating one app does not require building or updating the other.

## 4. Play Console publication

The workflows build and sign App Bundles and upload the files as GitHub Actions artifacts. They do **not** automatically submit or publish to Google Play. Create two separate Play Console app entries, complete each app's store listing, privacy/data-safety declarations, content rating and target-audience details, then upload its matching AAB to the correct listing and complete the Play Console release/review process.

Before production publication, test both apps on physical devices. Verify User app FCM, donation handoff and media playback; verify Admin sign-in, role restrictions, approvals, finance and notifications.
