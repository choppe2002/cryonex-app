# CryonexApp R8 / ProGuard release build configuration

# Preserve JNI native method signatures
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

-keep class com.main.Overlay {
    native <methods>;
}
-keep class com.main.FloatLogo {
    native <methods>;
}
-keep class com.main.FloatAimbot {
    native <methods>;
}
-keep class com.main.AuthManager {
    native <methods>;
}
-keep class com.main.SplashActivity {
    native <methods>;
}

# Preserve ESPView callbacks invoked from native JNI via GetMethodID
-keep class com.esp.ESPView {
    public void DrawHud(...);
    public void DrawPlayer(...);
    public void DrawAlert360(...);
    public void DrawVehicle(...);
    public void DrawItem(...);
    public void DrawGrenade(...);
    public void DrawCircle(...);
    public void DrawLine(...);
    public void DrawRect(...);
    public void DrawFilledRect(...);
    public void DrawText(...);
    public int getWidth();
    public int getHeight();
}

# Preserve Android manifest entrypoints
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.app.Application
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.content.BroadcastReceiver

-keep class com.main.CryonexApplication { *; }
-keep class com.main.VirtualSpaceManager { *; }
-keep class com.main.FirewallRuleStore { *; }
-keep class com.main.ShieldRulesStore { *; }
-keep class com.main.RootIptablesFirewall { *; }
-keep class com.main.RootShieldToolkit { *; }
-keep class com.main.LiveTelemetry { *; }
-keep class com.main.CryonexXposedHook { *; }
-keep class com.main.CryonexXposedHook$* { *; }
-keep class rikka.shizuku.** { *; }
-keep class rikka.sui.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
-dontwarn de.robv.android.xposed.**

# Strip verbose debug log calls in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Ignore optional compile-time annotation warnings in AndroidX dependencies
-dontwarn kotlin.**
-dontwarn kotlinx.**
-dontwarn org.jetbrains.**
-dontwarn javax.annotation.**
