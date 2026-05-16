# Keep Compose, Firebase, kotlinx-serialization defaults.
-keepclassmembers,allowobfuscation class * {
    @kotlinx.serialization.SerialName <fields>;
}
