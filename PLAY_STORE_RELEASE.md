# Zion Android Play Store signing

The repository builds two separate Android applications:

- **Zion User** — `com.ziontechnyp.churchplatform`
- **Zion Admin** — `com.ziontechnyp.churchadmin`

The release workflow signs both App Bundles with the configured upload keystore. Each app must have its own Play Console application/listing. The shared upload key can be used for both listings, or separate signing arrangements can be configured later.

The release build reads signing credentials only from environment variables. Never commit the keystore file, passwords, alias or Base64 keystore contents to this repository.

## 1. Create your private upload keystore

On a trusted computer with JDK installed, run:

```bash
keytool -genkeypair -v -keystore zion-upload-key.jks -keyalg RSA -keysize 2048 -validity 10000 -alias zion-upload
```

Keep the generated `zion-upload-key.jks` and its passwords in a secure password manager and offline backup. Losing the key may complicate future Play Store updates.

## 2. Convert the keystore to Base64

On macOS or Linux:

```bash
base64 -w 0 zion-upload-key.jks > zion-upload-key.base64
```

On Windows PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("zion-upload-key.jks")) | Set-Content -NoNewline zion-upload-key.base64
```

## 3. Add GitHub repository secrets

Open the native Android repository → Settings → Secrets and variables → Actions → New repository secret. Add these four secrets:

| Secret name | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Entire Base64 content from `zion-upload-key.base64` |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password you chose |
| `ANDROID_KEY_ALIAS` | `zion-upload` (or your chosen alias) |
| `ANDROID_KEY_PASSWORD` | Key password you chose |

Do not paste any password or private keystore content into ChatGPT, source code, issues or commits.

## 4. Build the two signed AABs

After all four secrets are saved, open Actions → **Signed Zion User and Admin Play Store App Bundles** → Run workflow. If both release builds succeed, GitHub Actions uploads separate artifacts:

- `zion-user-play-store-aab`
- `zion-admin-play-store-aab`

This workflow builds the App Bundles; it does not publish them to Google Play. Complete each Play Console listing, store listing, privacy/data safety, content rating, target audience and review submission separately.
