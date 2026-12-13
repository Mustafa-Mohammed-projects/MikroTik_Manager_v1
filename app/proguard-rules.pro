# --- MikroTik Manager R8 / ProGuard rules (Release) ---

# Keep line numbers for readable crash reports
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Room entities / DAOs / database
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *
-dontwarn androidx.room.paging.**

# Domain models are used via reflection-free code, but keep enum names (valueOf from DB strings)
-keepclassmembers enum com.mikrotik.manager.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ZXing (QR)
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# Android Keystore / javax.crypto are platform classes - nothing needed.

# WorkManager workers are instantiated reflectively
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Kotlin coroutines
-dontwarn kotlinx.coroutines.**
-keepclassmembernames class kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keepclassmembernames class kotlinx.coroutines.CoroutineExceptionHandler { *; }

# Kotlin metadata
-keep class kotlin.Metadata { *; }
