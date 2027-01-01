# Zion Android Play Store signing

The release build is configured to read signing credentials only from environment variables. Never commit the keystore file, passwords, alias or base64 keystore contents to this repository.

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

## 4. Build the signed AAB

After all four secrets are saved, open Actions → Signed Zion Play Store App Bundle → Run workflow. A signed `.aab` will be available as the `zion-play-store-aab` artifact if signing and the release build succeed.

This workflow builds the App Bundle; it does not publish it to Google Play. Play Console setup, store listing, privacy/data safety, content rating, target audience and review submission still need to be completed by the account owner.
