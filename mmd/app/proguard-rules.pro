# libGDX / Bullet: SWIG-generated JNI calls back into Java classes and reads math fields by name.
-keep class com.badlogic.gdx.physics.bullet.** { *; }
-keep class com.badlogic.gdx.math.** { *; }
-keep class com.badlogic.gdx.utils.BufferUtils { *; }
-keep class com.badlogic.gdx.utils.SharedLibraryLoader { *; }
-dontwarn com.badlogic.gdx.**
# junrar logs through slf4j (no binding is shipped: logging becomes a no-op)
-dontwarn org.slf4j.**
-keepnames class com.kinetrace.mmd.** { *; }
-keepnames class com.kinetrace.core.** { *; }
