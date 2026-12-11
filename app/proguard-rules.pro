# Keep generic signatures, annotations, and inner-class metadata required by Firestore & serialization
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Firestore data models used with toObject()/set()/get() and @IgnoreExtraProperties
-keepclassmembers class com.example.data.model.** {
    @com.google.firebase.firestore.* <fields>;
    @com.google.firebase.firestore.* <methods>;
    <init>(...);
    public <fields>;
    public <methods>;
}
-keep @com.google.firebase.firestore.IgnoreExtraProperties class com.example.data.model.** { *; }
-keep class com.example.data.model.** { *; }

# Keep Kotlin reflection metadata used by Firestore/Coroutines
-keep class kotlin.Metadata { *; }

# Keep WebView JS bridge safe if used and suppress benign R8 missing-class warnings for optional test/platform classes
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
