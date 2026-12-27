# Keep Media3 / ExoPlayer classes intact for reflection
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Keep KuroTV entry points and data models clean
-keep class com.kurotv.app.KuroApp { *; }
-keep class com.kurotv.app.ui.MainActivity { *; }
-keep class com.kurotv.app.ui.PlayerActivity { *; }
-keep class com.kurotv.app.data.** { *; }
-keep class com.kurotv.app.util.** { *; }

# Keep org.json & Android crypto APIs
-keep class org.json.** { *; }
-dontwarn org.json.**
