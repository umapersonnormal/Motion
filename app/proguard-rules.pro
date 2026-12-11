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
# Flogger (used by MediaPipe) finds its caller by walking the stack and matching class names:
# obfuscating it breaks MediaPipe graph initialisation ("no caller found on the stack").
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**
