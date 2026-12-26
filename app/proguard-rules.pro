# ProGuard / R8 rules for Suiji (AutoLedger)

# Room entities & DAOs
-keep class com.autoledger.suiji.data.** { *; }
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.autoledger.suiji.**$$serializer { *; }
-keepclassmembers class com.autoledger.suiji.** {
    *** Companion;
}
-keepclasseswithmembers class com.autoledger.suiji.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp & Zip4j
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn net.lingala.zip4j.**
-keep class net.lingala.zip4j.** { *; }
