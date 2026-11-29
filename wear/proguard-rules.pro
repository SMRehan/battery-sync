# kotlinx.serialization: keep generated serializers for the Data Layer payloads.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.rehansyed.batterysync.shared.**$$serializer { *; }
-keepclassmembers class com.rehansyed.batterysync.shared.** { *** Companion; }
-keepclasseswithmembers class com.rehansyed.batterysync.shared.** { kotlinx.serialization.KSerializer serializer(...); }

# WorkManager's Room database is created by reflection (getDeclaredConstructor); the release build must keep its generated
# implementation and no-arg constructor or the app dies in InitializationProvider at start (NoSuchMethodException).
-keep class * extends androidx.room.RoomDatabase { <init>(); }
