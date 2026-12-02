# R8 Full Obfuscation & Anti-Reverse-Engineering Rules
-optimizationpasses 3
-allowaccessmodification
-repackageclasses 'o'
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep Chaquopy Python runtime & JNI bridge intact
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# Keep AndroidX Security Crypto & Google Play Services Auth intact
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn okhttp3.**
-dontwarn okio.**

# Strip verbose/debug/info logs from release bytecode to prevent data leakage
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Keep Room Database implementations (WorkDatabase_Impl) & constructors intact for reflection
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class androidx.room.** { *; }
-keep class androidx.sqlite.** { *; }

# Keep WorkManager & AndroidX Startup Initializers intact
-keep class androidx.work.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class androidx.startup.** { *; }
-keep class * implements androidx.startup.Initializer {
    public <init>();
}
