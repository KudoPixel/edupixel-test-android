# Keep JNA and native EduPixel C ABI bindings intact under R8
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class com.example.edupixel.EduPixelNativeLibrary { *; }
-dontwarn java.awt.**
