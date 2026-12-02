# Release rules for Binance Demo.
#
# The libraries we use ship their own consumer rules (kotlinx.serialization, Room, Hilt, SQLCipher,
# Firebase, OkHttp, Retrofit, Credential Manager). Binance JSON is parsed through the JsonElement
# tree so there's no reflection, and the @Serializable nav keys are covered by the serialization
# rules. Only add a rule here if a release build actually breaks, and write down why.

# Remove verbose, debug and info logs in release. Warnings and errors stay.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Keep line numbers so Crashlytics stack traces are readable once the mapping file is uploaded.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
