# Release rules for Binance Demo (spec §9.5).
#
# Libraries ship their own consumer rules: kotlinx.serialization, Room, Hilt/Dagger, SQLCipher,
# Firebase, OkHttp and Credential Manager. The app parses Binance JSON through the JsonElement tree
# (no reflection), and its @Serializable navigation keys are covered by the serialization rules.
# Add a rule here only for a failure seen in a release build, with a note saying why.

# Strip verbose, debug and info logging from release builds. Warnings and errors stay.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Readable crash stack traces once the mapping file is uploaded (Crashlytics).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
