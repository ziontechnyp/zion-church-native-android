# Zion Church — Kotlin / Jetpack Compose Android starter + web companion

This project contains a pure native Android starter (Kotlin + Jetpack Compose) and a
separate responsive website for iPhone/iPad users.

## Android APK through GitHub Actions

1. Put these files in a GitHub repository and push them to its `main` branch.
2. Open the repository's **Actions** tab.
3. Select **Build Zion Church Android APK**.
4. Open a successful run and download the `zion-church-debug-apk` artifact.
5. Extract the ZIP to find the `.apk` file.

The workflow runs on `ubuntu-latest`, installs JDK 17 and Android SDK API 36,
creates the Gradle wrapper on the runner, and executes `./gradlew assembleDebug`.
No Android Studio installation is required on your computer.

**Important:** this produces a debug/testing APK. Google Play distribution requires
a signed release build, a protected signing key, Play Console setup, and store
compliance work.

## iPhone/iPad website

1. In GitHub, open **Settings → Pages**.
2. Set the publishing source to **GitHub Actions**.
3. Push a change under `web/`, or manually run **Deploy Zion Church Web Companion**.
4. Open the Pages URL in Safari on iPhone/iPad.

The `/web` folder is a website, not a native iOS application and not an App Store
build. A native iOS app needs a separate iOS project and Apple signing.

## Package identity

The Android package/application ID is `com.ziontechnyp.churchplatform`.
This keeps the package identity selected for the Zion Church Firebase app.

The starter intentionally does not overwrite an existing project automatically.
Merge the files carefully if putting them into a repository that already contains
an application or GitHub Actions workflows.
