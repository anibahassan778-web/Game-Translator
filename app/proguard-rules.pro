# Add project specific ProGuard rules here.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ML Kit Play Services & On-Device Translate / Language ID
-keep class com.google.mlkit.vision.text.** { *; }
-dontwarn com.google.mlkit.vision.text.**
-keep class com.google.mlkit.nl.translate.** { *; }
-dontwarn com.google.mlkit.nl.translate.**
-keep class com.google.mlkit.nl.languageid.** { *; }
-dontwarn com.google.mlkit.nl.languageid.**

# Keep Room entities
-keep class com.example.data.local.** { *; }
