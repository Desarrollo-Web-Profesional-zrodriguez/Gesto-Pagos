# ==============================================================================
# ProGuard / R8 rules for Google ML Kit Face Detection & CameraX in Release APK
# Prevents R8 from stripping FaceRegistrar, Dynamite bundled native creators,
# JNI callbacks, and Flutter platform-channel bridge classes.
# ==============================================================================

-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_face_bundled.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
-keep class com.google.android.gms.dynamic.** { *; }
-keep class com.google.android.odml.image.** { *; }
-keep class com.google.firebase.components.** { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar { *; }

-keep class com.google_mlkit_face_detection.** { *; }
-keep class com.google_mlkit_commons.** { *; }
-keep class androidx.camera.** { *; }

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

-dontwarn com.google.mlkit.**
-dontwarn com.google.android.odml.**
-dontwarn javax.annotation.**
