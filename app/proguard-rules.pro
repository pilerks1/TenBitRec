# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# remove log calls
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
}


# Native code finds this object, registers its functions and calls its callbacks by name (JNI_OnLoad
# in jni_bridge.cpp).
-keep class com.pilerks1.tenbitrec.camera.processing.NativeEngineLibrary {
    native <methods>;
    public static void onPhotoFrame(long, int, long, java.nio.ByteBuffer);
    public static void onPhotoDeveloped(long, int, long, java.nio.ByteBuffer, int, int, int, java.lang.String);
}
