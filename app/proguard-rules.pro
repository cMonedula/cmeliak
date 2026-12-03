# Enable R8 shrinking & obfuscation while preserving WebView JS bridges
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface,AnnotationDefault,InnerClasses,EnclosingMethod,Signature
