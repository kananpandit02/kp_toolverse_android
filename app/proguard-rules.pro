# KP ToolVerse — Production R8 / ProGuard Rules

# Preserve WebView JavaScript bridge methods
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class app.vercel.kananpandit.toolverse.MainActivity$DownloadBridge {
    public *;
}

# Preserve PdfBox-Android text extraction for offline Find in Page
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.**
-dontwarn org.bouncycastle.**
-dontwarn javax.imageio.**
-dontwarn java.awt.**
-dontwarn org.apache.commons.**

# Keep AndroidX & JSON intact
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*
