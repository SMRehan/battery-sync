# kotlinx.serialization: keep generated serializers for the Data Layer payloads.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.rehansyed.batterysync.shared.**$$serializer { *; }
-keepclassmembers class com.rehansyed.batterysync.shared.** { *** Companion; }
-keepclasseswithmembers class com.rehansyed.batterysync.shared.** { kotlinx.serialization.KSerializer serializer(...); }
