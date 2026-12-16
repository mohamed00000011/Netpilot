# Netpilot ProGuard/R8 rules.
# Keep everything the app loads at runtime by name (Room, WorkManager, receivers,
# VpnService, FileProvider, updater models) so release shrinking never removes it.

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# App entry points declared in AndroidManifest.xml.
-keep class com.netpilot.app.NetpilotApp { *; }
-keep class com.netpilot.app.MainActivity { *; }
-keep class com.netpilot.app.service.vpn.NetpilotVpnService { *; }
-keep class com.netpilot.app.service.receiver.** { *; }
-keep class com.netpilot.app.service.tile.NetpilotTileService { *; }
-keep class com.netpilot.app.service.widget.NetpilotWidgetProvider { *; }

# Room database, entities and DAOs (generated implementations and reflection).
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Database class * { *; }
-keepclassmembers class * {
    @androidx.room.* <methods>;
    @androidx.room.* <fields>;
}

# WorkManager instantiates Workers by class name.
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.netpilot.app.service.worker.** { *; }

# FileProvider used by the in-app updater.
-keep class androidx.core.content.FileProvider { *; }
-keep class com.netpilot.app.data.update.** { *; }
-keep class com.netpilot.app.domain.model.UpdateInfo { *; }
-keep class com.netpilot.app.domain.model.AnomalyEvent { *; }
-keep class com.netpilot.app.domain.model.** { *; }

# BuildConfig constants read at runtime (update URL, version code/name).
-keepclassmembers class com.netpilot.app.BuildConfig {
    public static final java.lang.String *;
    public static final int *;
    public static final long *;
    public static final boolean *;
}

# Keep Kotlin metadata and coroutine debug names harmless.
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
