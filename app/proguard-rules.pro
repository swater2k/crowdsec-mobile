# R8 rules for release builds.
#
# Libraries normally ship these as consumer rules. With AGP 9 the WorkManager rule for
# its Room database did not take effect (crash on start: NoSuchMethodException
# WorkDatabase_Impl.<init>), so the reflective entry points are kept explicitly here.

# --- Room / WorkManager ----------------------------------------------------------------------
# Room creates the generated *_Impl database class through its no-arg constructor.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
# WorkManager instantiates workers by class name.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.InputMerger { <init>(); }

# --- Glance widgets ------------------------------------------------------------------------------
# Widget actions are instantiated by class name.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# --- kotlinx.serialization ---------------------------------------------------------------------
# Generated serializers are looked up via the Companion / $$serializer classes
# (API models and the type-safe navigation routes).
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses,Signature
-keepclassmembers @kotlinx.serialization.Serializable class tech.robben.csmobile.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class tech.robben.csmobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class tech.robben.csmobile.**$$serializer { *; }

# --- Ktor / OkHttp: optional dependencies that are not present on Android ----------------------
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
