# Bouncy Castle is only used for Argon2id; it references JDK-only classes R8 cannot see on Android.
-dontwarn javax.naming.**
-dontwarn org.bouncycastle.jsse.**
# Strip all android.util.Log calls from release builds, so nothing can leak to logcat.
-assumenosideeffects class android.util.Log { *; }
