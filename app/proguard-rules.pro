# Keep Android manifest components intact during R8 shrinking
-keep class com.wallet.shortcut.WalletTileService { *; }
-keep class com.wallet.shortcut.LockScreenWalletActivity { *; }
-keep class com.wallet.shortcut.WalletPreferencesActivity { *; }
-keep class com.wallet.shortcut.PaySwitchNotificationListener { *; }

# Keep ML Kit / Firebase ComponentRegistrar constructors & getComponents() under R8 full mode
# (fixes NullPointerException in genai-prompt checkStatus() when R8 strips CommonComponentRegistrar.<init>())
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    public java.util.List getComponents();
}
-keep class com.google.mlkit.common.internal.MlKitInitProvider { *; }
-keep class com.google.mlkit.common.internal.MlKitComponentDiscoveryService { *; }
