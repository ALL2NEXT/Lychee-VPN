# Add project specific ProGuard rules here.

# JNI_OnLoad resolves these classes by their original names in Release builds.
-keep class io.github.all2next.vpn.core.platform.security.NativeSecurityDetector { *; }
-keep class io.github.all2next.vpn.core.platform.security.NativeSecurityActions { *; }
-keep class io.github.all2next.vpn.core.network.transport.NativeTransportCrypto { *; }

# HEV is the runtime-selected Android TUN adapter used by all proxy cores.
-keep class io.github.all2next.vpn.core.engine.tun.** { *; }

# Keep data models for Gson
-keep class io.github.all2next.vpn.shared.model.** { *; }
-keep interface io.github.all2next.vpn.shared.model.** { *; }
-keep class io.github.all2next.vpn.modules.account.data.model.** { *; }
-keep class io.github.all2next.vpn.modules.notification.data.ClientNotificationFeed { *; }
-keep class io.github.all2next.vpn.modules.notification.data.NotificationActionResponse { *; }
-keep class io.github.all2next.vpn.modules.settings.update.** { *; }
-keep class io.github.all2next.vpn.core.database.NodeGroup* { *; }
-keep class io.github.all2next.vpn.modules.account.api.AccountInfo { *; }
-keep class io.github.all2next.vpn.modules.account.api.AccountDeviceInfo { *; }
-keep class io.github.all2next.vpn.modules.account.api.AccountDeviceQuota { *; }
-keep class io.github.all2next.vpn.modules.account.api.AccountTraffic* { *; }
-keep class io.github.all2next.vpn.modules.notification.api.ClientNotification { *; }
-keep class io.github.all2next.vpn.modules.connection.traffic.TrafficReportRequest { *; }
-keep class io.github.all2next.vpn.modules.connection.traffic.TrafficReportResponse { *; }
-keep class io.github.all2next.vpn.modules.security.data.SecurityFindingReportRequest { *; }
-keep class io.github.all2next.vpn.modules.security.data.SecurityReportResponse { *; }
-keep class io.github.all2next.vpn.modules.connection.traffic.PendingDailyTrafficRecord { *; }
-keepattributes Signature
-keepattributes *Annotation*

# Keep Room entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *

# Retrofit
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes *Annotation*
-keep class retrofit2.** { *; }
-keepclasseswithmembers class * {
    @retrofit2.http.* <methods>;
}
-keep interface io.github.all2next.vpn.modules.account.data.AccountApi { *; }
-keep interface io.github.all2next.vpn.modules.connection.traffic.TrafficReportApi { *; }
-keep interface io.github.all2next.vpn.modules.security.data.SecurityReportApi { *; }
-keep interface io.github.all2next.vpn.modules.notification.data.NotificationApi { *; }
-keep interface io.github.all2next.vpn.modules.subscription.SubscriptionApi { *; }
-keep interface io.github.all2next.vpn.modules.settings.update.AppUpdateApi { *; }
-keep class kotlin.coroutines.Continuation

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }

# Clash subscription YAML parsing
-keep class org.yaml.snakeyaml.** { *; }
-dontwarn org.yaml.snakeyaml.**

# SQLCipher (JNI depends on internal field/method names; do not obfuscate)
-keep class net.sqlcipher.** { *; }
-dontwarn net.sqlcipher.**
# Future-proof if migrating to newer sqlcipher-android package names
-keep class net.zetetic.database.sqlcipher.** { *; }
-dontwarn net.zetetic.database.sqlcipher.**

# Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# Remove verbose/debug/info logs; retain warnings and errors for security diagnostics.
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
    public static int i(...);
}
