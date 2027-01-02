# Publish Zion User and Zion Admin as two separate Google Play apps

Zion is published as **two independent Play Store applications**, not one combined User/Admin app. Create a separate Play Console app listing for each package:

| Play Store app | Android application ID |
|---|---|
| Zion User | `com.ziontechnyp.churchplatform` |
| Zion Admin | `com.ziontechnyp.churchadmin` |

Each application has its own launcher, app data, Android package identity, signing key and App Bundle (.aab). Installing one does not install the other. A shared GitHub source repository or shared API does not combine the Play Store apps.

## 1. Create two separate upload keys

Generate a different key for each app on a trusted computer. Do not reuse the User key for Admin.

Zion User:
```bash
keytool -genkeypair -v -keystore zion-user-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias zion-user-upload
```

Zion Admin:
```bash
keytool -genkeypair -v -keystore zion-admin-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias zion-admin-upload
```

Keep both keystores and their passwords securely backed up. Losing an upload key can complicate future updates. Each key must be registered as the upload key for its own Play Console app, while Google Play App Signing is completed separately for each app.

Convert each keystore to Base64.

Linux:
```bash
base64 -w 0 zion-user-upload-key.jks > zion-user-upload-key.base64
base64 -w 0 zion-admin-upload-key.jks > zion-admin-upload-key.base64
```

macOS (BSD `base64`):
```bash
base64 < zion-user-upload-key.jks | tr -d '\\n' > zion-user-upload-key.base64
base64 < zion-admin-upload-key.jks | tr -d '\\n' > zion-admin-upload-key.base64
```

Windows PowerShell:
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("zion-user-upload-key.jks")) | Set-Content -NoNewline zion-user-upload-key.base64
[Convert]::ToBase64String([IO.File]::ReadAllBytes("zion-admin-upload-key.jks")) | Set-Content -NoNewline zion-admin-upload-key.base64
```

## 2. Add separate GitHub Actions secrets

In GitHub → native Android repository → Settings → Secrets and variables → Actions, add these eight secrets. Use the values belonging to the matching keystore:

| Zion User secret | Zion Admin secret |
|---|---|
| `ZION_USER_KEYSTORE_BASE64` | `ZION_ADMIN_KEYSTORE_BASE64` |
| `ZION_USER_KEYSTORE_PASSWORD` | `ZION_ADMIN_KEYSTORE_PASSWORD` |
| `ZION_USER_KEY_ALIAS` | `ZION_ADMIN_KEY_ALIAS` |
| `ZION_USER_KEY_PASSWORD` | `ZION_ADMIN_KEY_PASSWORD` |

Do not paste passwords, private keys or Base64 keystore contents into ChatGPT, source code, issues or commits.

## 3. Build Zion User only

In GitHub Actions, run **Release Zion User Android App**. It builds only `:app:bundleRelease` and uploads `zion-user-play-store-aab`.

Alternatively, push a release tag such as `zion-user-v1.0.0`. A tag sets `versionName` from the tag; manual workflow runs use a run-based version name.

Upload that AAB only to the **Zion User** Play Console listing (`com.ziontechnyp.churchplatform`). Register the Zion User upload certificate for this listing.

## 4. Build Zion Admin only

In GitHub Actions, run **Release Zion Admin Android App**. It builds only `:admin-app:bundleRelease` and uploads `zion-admin-play-store-aab`.

Alternatively, push a release tag such as `zion-admin-v1.0.0`. A tag sets `versionName` from the tag; manual workflow runs use a run-based version name.

Upload that AAB only to the **Zion Admin** Play Console listing (`com.ziontechnyp.churchadmin`). Register the Zion Admin upload certificate for this listing.

Each workflow can be run independently; publishing or updating one app does not require building or updating the other. CI assembles both release bundles without production signing as a compilation check.

## 5. Complete Google Play publication separately

The workflows build and sign App Bundles and upload them as GitHub Actions artifacts. They do **not** automatically submit or publish to Google Play. Create two separate Play Console app entries, complete each app's store listing, upload its own 512 × 512 store icon and screenshots, complete privacy/data-safety declarations, content rating and target-audience details, then upload its matching AAB to the correct listing and complete the Play Console release/review process.

Before production publication, test both apps on physical devices. Verify User app FCM, donation handoff and media playback; verify Admin sign-in, role restrictions, approvals, finance and notifications.
