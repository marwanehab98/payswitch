# PaySwitch

A lightweight, Material 3 Expressive Android app for quickly managing and switching contactless NFC payment wallets without Developer Options, Shizuku, root, or Accessibility Services.

## Features

- **Wallet Apps Hub:** Automatically discovers installed NFC payment apps (`HostApduService` / `OffHostApduService`) and Google Wallet, detects the currently active default wallet app via `CardEmulation.isDefaultServiceForCategory`, and highlights it with a live **Default** badge.
- **Quick Settings Tile:** Displays the active default wallet in the tile subtitle. Short-press opens your active default wallet app directly (with native shade collapse via `startActivityAndCollapse`); long-press opens PaySwitch.
- **Material You Lock Screen & App Shortcuts:** Provides dedicated, system-color-tinted shortcuts for **NFC & contactless payments** and **Default apps** (zero duplicates with the app launcher).
- **Show / Hide Controls:** Manage which detected NFC apps appear on the Home tab.
- **Material 3 Expressive UI:** Dynamic wallpaper-tinted surfaces, Essentials-inspired floating pill tab bar + quick-switch companion button, Pixel-native adaptive & themed monochrome icon, and finger-tracking predictive back navigation.
- **Minimal Permissions:** Uses only the normal install-time `android.permission.NFC` permission (no runtime prompts, no internet permission, no `QUERY_ALL_PACKAGES`, compatible with Android Advanced Protection Mode).

## Building

Requires JDK 17 and Android SDK Platform 37 (`minSdk = 34`, `targetSdk = 36`, `compileSdk = 37`):

```bash
./gradlew testDebugUnitTest assembleRelease
```

The release APK is written to `app/build/outputs/apk/release/app-release.apk`.
