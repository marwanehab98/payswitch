# Manifest components (activities, services, tile) are kept by AAPT-generated rules; no blanket
# `{ *; }` keeps for app classes so R8 can still shrink and obfuscate their internals.

# Keep ML Kit / Firebase ComponentRegistrar constructors & getComponents() under R8 full mode
# (fixes NullPointerException in genai-prompt checkStatus() when R8 strips CommonComponentRegistrar.<init>())
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    public java.util.List getComponents();
}
-keep class com.google.mlkit.common.internal.MlKitInitProvider { *; }
-keep class com.google.mlkit.common.internal.MlKitComponentDiscoveryService { *; }
