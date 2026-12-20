# SnapVM Studio Release R8 / ProGuard Rules

# Preserve source file and line numbers for readable crash diagnostics
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep Application, MainActivity, Services, and Widget entry points
-keep class com.ruralerides.snapvm.SnapVmApplication { *; }
-keep class com.ruralerides.snapvm.MainActivity { *; }
-keep class com.ruralerides.snapvm.service.QemuForegroundService { *; }
-keep class com.ruralerides.snapvm.service.** { *; }
-keep class com.ruralerides.snapvm.widget.** { *; }

# Keep custom SurfaceView display renderer
-keep class com.ruralerides.snapvm.ui.components.NativeDisplaySurfaceView { *; }

# Keep Room entities, DAOs, database, and generated implementations
-keep class com.ruralerides.snapvm.data.** { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>(...);
}

# Keep VM config models, QMP JSON models, SnapVM/CVBI archive importers, and virtualization engines
-keep class com.ruralerides.snapvm.engine.** { *; }
-keep class com.ruralerides.snapvm.viewmodel.VmPerformanceTier { *; }
-keep class com.ruralerides.snapvm.viewmodel.PickedSafFile { *; }
-keep class com.ruralerides.snapvm.viewmodel.AppTab { *; }
-keep class com.ruralerides.snapvm.viewmodel.ResolutionScalingMode { *; }
-keep class com.ruralerides.snapvm.viewmodel.CursorInputMode { *; }
-keep class com.ruralerides.snapvm.ui.theme.OsVisualTheme { *; }

# Keep Android org.json and OkHttp / Kotlin Coroutines reflection targets
-keep class org.json.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Preserve Kotlin metadata and enum values/valueOf
-keep class kotlin.Metadata { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve Parcelable CREATORs and JNI native method signatures
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Preserve zstd-jni, commons-compress, and tukaani xz native/codec classes
-keep class com.github.luben.zstd.** { *; }
-dontwarn com.github.luben.zstd.**
-dontwarn org.apache.commons.compress.**

# Preserve WorkManager ListenableWorker subclasses and Glance AppWidgets
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { *; }

# Suppress optional ML Kit / ZXing / Compose warnings under R8
-dontwarn com.google.mlkit.**
-dontwarn com.google.zxing.**
-dontwarn androidx.biometric.**

