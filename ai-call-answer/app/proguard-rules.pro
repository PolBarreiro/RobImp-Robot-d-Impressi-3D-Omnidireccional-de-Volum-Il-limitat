# MediaPipe GenAI ships JNI entry points that are resolved reflectively.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn autovalue.shaded.**
-dontwarn com.google.auto.value.**

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# kotlinx.serialization keeps generated serializers on @Serializable classes.
-keepclassmembers class com.polbarreiro.aicallanswer.** {
    *** Companion;
}
-keepclasseswithmembers class com.polbarreiro.aicallanswer.** {
    kotlinx.serialization.KSerializer serializer(...);
}
