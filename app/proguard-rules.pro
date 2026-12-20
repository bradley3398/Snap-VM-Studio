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

# Keep Phase 1 Shared Zero-Copy Core Backbone & JNI Bridges (R8 Full-Mode safe)
-keep class com.ruralerides.snapvm.core.** { *; }
-keepclassmembers class com.ruralerides.snapvm.core.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class com.ruralerides.snapvm.core.** {
    native <methods>;
}

# Keep Phase 2 Bionic Proton ARM64EC / FEXCore / Wayland Wine Engine models & enums
-keep class com.ruralerides.snapvm.core.wine.** { *; }
-keepclassmembers class com.ruralerides.snapvm.core.wine.** { *; }

# Keep Phase 3 Rootless Linux PRoot / OCI / Desktop Portal Engine models & enums
-keep class com.ruralerides.snapvm.core.linux.** { *; }
-keepclassmembers class com.ruralerides.snapvm.core.linux.** { *; }

# Keep Phase 4 QEMU / KVM / AVF Hypervisor, QCOW2 Snapshot & QGA Engine models & enums
-keep class com.ruralerides.snapvm.core.qemu.** { *; }
-keepclassmembers class com.ruralerides.snapvm.core.qemu.** { *; }

# Keep Phase 5 Unified Diagnostics, Live Benchmark Suite & SPDX License Registry models
-keep class com.ruralerides.snapvm.core.diagnostics.** { *; }
-keepclassmembers class com.ruralerides.snapvm.core.diagnostics.** { *; }
-keep class com.ruralerides.snapvm.core.licenses.** { *; }
-keepclassmembers class com.ruralerides.snapvm.core.licenses.** { *; }

# Preserve optional Android Virtualization Framework (AVF) reflection on API 34+
-dontwarn android.system.virtualmachine.**

# Suppress optional ML Kit / ZXing / Compose warnings under R8
-dontwarn com.google.mlkit.**
-dontwarn com.google.zxing.**
-dontwarn androidx.biometric.**


