# With AGP 9, the consumer rules of these libraries are not sufficient. Without these rules,
# the app stops at start: NoSuchMethodException WorkDatabase_Impl.<init>.

# Room makes the generated database class with its constructor that has no arguments.
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# WorkManager and Glance make these classes from their names.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.InputMerger { <init>(); }
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# kotlinx.serialization finds the generated serializers through these classes.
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

# Ktor and OkHttp refer to classes that Android does not have.
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
