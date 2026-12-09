# Tap to Pay

A lightweight, 100% offline Material 3 Expressive Android app for managing contactless NFC payment wallets and tracking card/wallet spending on-device without Developer Options, Shizuku, root, or Accessibility Services.

## Features

- **Wallet Apps Hub:** Automatically discovers installed NFC payment apps (`HostApduService` / `OffHostApduService`) and Google Wallet, detects the currently active default wallet app via `CardEmulation.isDefaultServiceForCategory`, and highlights it with a live **Default** badge.
- **Offline Spending Tracker (v2.0.0):** Captures purchase alerts from your selected wallet and bank apps locally via `NotificationListenerService` (with an `onListenerConnected()` active-notification sweep) and stores them in a private on-device SQLite database.
- **On-Device Gemini Nano + Heuristic Fallback:** Parses English and Arabic purchase alerts (including Arabic-Indic digits `٠-٩` and Egyptian currency shorthands like `LE`/`ج.م`/`جنيه` → `EGP`) using ML Kit GenAI Prompt API (`Gemini Nano` via Android AICore) with an anti-hallucination amount guardrail and instant deterministic fallback.
- **Activity Tab & CSV Export:** Monthly spending totals per currency, category breakdown across 8 fixed categories, wallet/category filter chips, daily transaction feed, manual add/edit/delete, live **Test on-device parser** tool, and RFC-4180 CSV export.
- **Quick Settings Tile:** Displays the active default wallet in the tile subtitle. Short-press opens your active default wallet app directly (with native shade collapse via `startActivityAndCollapse`); long-press opens Tap to Pay.
- **Material You Lock Screen & App Shortcuts:** Dedicated, system-color-tinted shortcuts for **NFC & contactless payments** and **Default apps**.
- **Material 3 Expressive UI:** Dynamic wallpaper-tinted surfaces, floating pill tab bar + quick-switch companion button, Pixel-native adaptive & themed monochrome icon, and finger-tracking predictive back navigation across all tabs and sub-screens.
- **100% Offline & Minimal Permissions:** Uses only `android.permission.NFC` and AICore's on-device `BIND_SERVICE` (zero `INTERNET` or `ACCESS_NETWORK_STATE` permissions; compatible with Android Advanced Protection Mode).

## Building

Requires JDK 17 and Android SDK Platform 37.1 (`minSdk = 34`, `targetSdk = 37`, `compileSdk = 37.1`):

```bash
./gradlew testDebugUnitTest lintDebug detektMain ktlintCheck assembleRelease
```

The release APK is written to `app/build/outputs/apk/release/app-release.apk`. Device-only tests (SQLCipher
migration) run with `./gradlew connectedDebugAndroidTest`.

### Release signing

Release builds are signed with the key described in a git-ignored `keystore.properties` at the project root:

```properties
storeFile=/absolute/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Without that file (for example on CI) the release build falls back to the debug key, so it still assembles but
cannot update an installed release-signed copy. Keep the keystore and its passwords backed up: losing them means
future versions cannot be installed over existing ones.
