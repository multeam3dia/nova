# Rules for R8 in the release build. The libraries (Compose, Media3, Room,
# WorkManager, OkHttp, kotlinx.serialization) ship their own rules. Add here
# only rules that the app code itself needs.

# Keep line numbers so crash reports stay readable. The mapping file in
# app/build/outputs/mapping/release/ restores the original names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
