-keepattributes *Annotation*,InnerClasses,Signature,Exceptions
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.gson.** { *; }
-keep class org.tensorflow.lite.** { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_genai_prompt.** { *; }

# Room 2.6.1 rule omits constructor in R8 full mode; required by WorkManager WorkDatabase_Impl
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.work.** { *; }
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Navigation3 NavKey routes & ViewModel constructors
-keep class * implements androidx.navigation3.runtime.NavKey { *; }
-keep class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# Kotlinx Serialization across app models & Navigation3 keys
-keep,includedescriptorclasses class com.cliplist.app.**$$serializer { *; }
-keepclassmembers class com.cliplist.app.** {
    *** Companion;
    static *** INSTANCE;
}

-dontwarn com.google.errorprone.annotations.**
-dontwarn org.slf4j.**
