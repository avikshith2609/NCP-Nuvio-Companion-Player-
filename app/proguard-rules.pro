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

# Keep line numbers for readable stack traces (mapping.txt is needed to retrace)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Media3 UI internals accessed via reflection
# CustomDefaultTimeBar
-keepclassmembers class androidx.media3.ui.DefaultTimeBar {
    private android.graphics.Rect scrubberBar;
    private android.graphics.Rect progressBar;
    private void startScrubbing(long);
}
# PlayerActivity
-keepclassmembers class androidx.media3.ui.PlayerControlView {
    private androidx.media3.ui.TrackNameProvider trackNameProvider;
}

# Keep class and method names readable (the code is open source anyway): the error details shown
# in the player then say exactly where a problem happened, without a mapping file
-dontobfuscate

# Network folders: smbj (SMB 2/3) and dcerpc (a host's shares). smbj routes its events through
# mbassador, which finds its handlers by reflection; Kerberos (javax.security.auth.kerberos,
# org.ietf.jgss) and slf4j bindings are not on Android and are never used here.
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keep class com.rapid7.client.dcerpc.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn com.rapid7.**
-dontwarn org.bouncycastle.**
-dontwarn javax.security.auth.kerberos.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.el.**
-dontwarn org.slf4j.**
-dontwarn java.beans.**
