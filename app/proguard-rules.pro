# Keep Android manifest components intact during R8 shrinking
-keep class com.wallet.shortcut.WalletTileService { *; }
-keep class com.wallet.shortcut.LockScreenWalletActivity { *; }
-keep class com.wallet.shortcut.WalletPreferencesActivity { *; }
