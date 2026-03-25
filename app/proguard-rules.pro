# =============================================
# R8 Hardened Obfuscation Rules
# =============================================

-repackageclasses ''
-allowaccessmodification
-overloadaggressively
-adaptclassstrings
-adaptresourcefilenames
-adaptresourcefilecontents

-dontwarn kotlin.reflect.jvm.internal.**
-keepattributes Exceptions,InnerClasses,Signature
-renamesourcefileattribute ''
-keepattributes !SourceFile,!LineNumberTable

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
}

-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNull(...);
    public static void checkNotNullParameter(...);
    public static void checkParameterIsNotNull(...);
    public static void checkNotNullExpressionValue(...);
    public static void checkExpressionValueIsNotNull(...);
    public static void checkReturnedValueIsNotNull(...);
    public static void throwUninitializedPropertyAccessException(...);
}

-keep class * extends androidx.room.RoomDatabase { void <init>(); }
-keep @androidx.room.Entity class * { *; }
-keepclassmembers @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

-keep class net.sqlcipher.** { *; }
-keep class net.sqlcipher.database.** { *; }
-dontwarn net.sqlcipher.**

-keepattributes Signature
-keepattributes *Annotation*
-keep class com.google.gson.** { *; }

-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep class okio.** { *; }

-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory { void <init>(); }
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler { void <init>(); }
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

-keep class com.game.puzzle2048.storage.PhotoEntity { *; }

-keep class androidx.security.crypto.** { *; }
-dontwarn androidx.security.crypto.**

-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**
