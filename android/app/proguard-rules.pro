# Bouncy Castle is only used for Argon2id; it references JDK-only classes R8 cannot see on Android.
-dontwarn javax.naming.**
-dontwarn org.bouncycastle.jsse.**
# ML Kit finds its parts by name and creates them by reflection. Its own rules forget the constructors, and without
# this the scanner crashes in release builds only.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
# Strip all android.util.Log calls from release builds, so nothing can leak to logcat.
-assumenosideeffects class android.util.Log { *; }
