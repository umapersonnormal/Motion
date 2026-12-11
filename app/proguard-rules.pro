# MediaPipe Tasks: JNI + protobuf-lite reflection.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.auto.value.**
-dontwarn javax.lang.model.**
-dontwarn com.google.errorprone.annotations.**
# Core engine (pure Kotlin) - keep names readable in crash reports.
-keepnames class com.kinetrace.core.** { *; }
