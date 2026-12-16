# The rules from AOSP are located in proguard.flags file, we can just maintain Lawnchair related rules here.

# Optimization options.
-allowaccessmodification
-dontusemixedcaseclassnames
-allowaccessmodification
-keepattributes InnerClasses, *Annotation*, Signature, SourceFile, LineNumberTable

# [Harbor] Keep class and member names so Crashlytics and Play vitals show readable stack traces without
# uploading mapping files (the Crashlytics Gradle plugin needs google-services, which Harbor does not use).
# R8 still shrinks and optimizes; Harbor is open source, so renaming hid nothing.
#
# Not -dontobfuscate: below API 34 R8 desugars records into a synthetic class it first names java.lang.Record and
# renames to com.android.tools.r8.RecordTag when obfuscating. With -dontobfuscate it shipped as java.lang.Record,
# with other synthetics merged into it (gRPC's ServiceLoader iterator among them). On Android 14+ the system's own
# java.lang.Record wins, so Firestore crashed on its first connection: NoSuchMethodError Record.m() right after
# sign-in. Only R8's own synthetics get renamed now.
-keepnames class !java.lang.Record, !com.android.tools.r8.**, ** { *; }

# Remove some Kotlin overhead
-processkotlinnullchecks remove

# Common rules.
-keep class android.window.** { *; }
-keep class android.view.** { *; }

-keepclassmembers class * implements android.os.Parcelable {
  public static final ** CREATOR;
}

# [Harbor] Keep enum values()/valueOf(). Compose saves some enums (for example material3 SheetValue in
# rememberModalBottomSheetState) into the saved-instance Bundle as Serializable, and restoring them calls
# Enum.valueOf, which needs values() by reflection. Without this, reopening Settings after the process was
# killed crashed with NoSuchMethodException: SheetValue.values. AGP's default ProGuard file has the same
# rule, but this build does not use it.
-keepclassmembers enum * {
  public static **[] values();
  public static ** valueOf(java.lang.String);
}

# Lawnchair specific rules.
-keep,allowshrinking,allowoptimization class com.ilieinc.harborlauncher.HarborProto$* { *; }
-keep,allowshrinking,allowoptimization class com.ilieinc.harborlauncher.HarborApp { *; }
-keep,allowshrinking,allowoptimization class com.ilieinc.harborlauncher.HarborLauncher { *; }
-keep,allowshrinking,allowoptimization class com.ilieinc.harborlauncher.compatlib.** { *; }

-keep,allowshrinking,allowoptimization class com.google.protobuf.Timestamp { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# We intentionally remove it to replace Smartspacer's widget popup with our own Launcher3 popup
-dontwarn com.skydoves.balloon.*

# This shouldn't concern us much
-dontwarn androidx.window.extensions.**
-dontwarn androidx.window.sidecar.**
