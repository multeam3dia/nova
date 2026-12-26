# Rules for R8 in the release build. The libraries (Compose, Media3, Room,
# WorkManager, OkHttp, kotlinx.serialization) ship their own rules. Add here
# only rules that the app code itself needs.

# Keep line numbers so crash reports stay readable. The mapping file in
# app/build/outputs/mapping/release/ restores the original names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# lifecycle-runtime-compose 2.8 looks up the older Compose LocalLifecycleOwner by
# reflection, so both Compose versions share one value. Without this rule R8
# renames the class, the lookup fails, and the app crashes at start with
# "CompositionLocal LocalLifecycleOwner not present".
-keep class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
    public static androidx.compose.runtime.ProvidableCompositionLocal getLocalLifecycleOwner();
}
