import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

fun quoteBuildConfig(value: String): String =
    "\"" + value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r") + "\""

// The same version name always gives the same version code, local and in CI.
// Version.codeOf in the app uses the same rule; a unit test checks both.
fun versionCodeOf(name: String): Int {
    fun part(index: Int): Int = name.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .split('.', '_')
        .getOrNull(index)
        ?.takeWhile { it.isDigit() }
        ?.toIntOrNull() ?: 0
    val major = part(0).coerceIn(0, 200)
    val minor = part(1).coerceIn(0, 999)
    val patch = part(2).coerceIn(0, 9999)
    return major * 10_000_000 + minor * 10_000 + patch
}

// Client-IDs sind öffentlich, keine Secrets. Sie kommen aus einer Gradle-Property
// oder Umgebungsvariable; im Release-Workflow aus Repository-Variablen.
val simklClientId = (providers.gradleProperty("SIMKL_CLIENT_ID").orNull
    ?: providers.environmentVariable("SIMKL_CLIENT_ID").orNull)
    ?.trim().orEmpty()
val malClientId = (providers.gradleProperty("MAL_CLIENT_ID").orNull
    ?: providers.environmentVariable("MAL_CLIENT_ID").orNull)
    ?.trim().orEmpty()
val mdbListClientId = (providers.gradleProperty("MDBLIST_CLIENT_ID").orNull
    ?: providers.environmentVariable("MDBLIST_CLIENT_ID").orNull)
    ?.trim().orEmpty()

// Fixed key: Android installs an update only from the same key. The key comes
// from signing/nova.jks (local) or from the repository secrets (CI). Debug builds
// and tests run without it; a release build stops when the key is missing.
val signingPropsFile = rootProject.file("signing/keystore.properties")
val signingProps = if (signingPropsFile.exists()) {
    Properties().apply { signingPropsFile.inputStream().use { load(it) } }
} else {
    null
}
val signingKeyFile: File? = if (signingProps != null) {
    signingProps.getProperty("storeFile").orEmpty().trim()
        .takeIf { it.isNotEmpty() }?.let { rootProject.file(it) }
} else {
    System.getenv("KEYSTORE_FILE").orEmpty().trim()
        .takeIf { it.isNotEmpty() }?.let { file(it) }
}
val signingStorePassword =
    if (signingProps != null) signingProps.getProperty("storePassword")
    else System.getenv("KEYSTORE_PASSWORD")
val signingKeyAlias =
    if (signingProps != null) signingProps.getProperty("keyAlias")
    else System.getenv("KEY_ALIAS")
val signingKeyPassword =
    if (signingProps != null) signingProps.getProperty("keyPassword")
    else System.getenv("KEY_PASSWORD")
val signingProblem: String? = when {
    signingKeyFile == null || !signingKeyFile.exists() ->
        "Signaturschlüssel fehlt. Lege signing/keystore.properties und signing/nova.jks an " +
            "oder setze KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS und KEY_PASSWORD."
    signingStorePassword.isNullOrBlank() || signingKeyAlias.isNullOrBlank() ||
        signingKeyPassword.isNullOrBlank() ->
        "Signaturschlüssel unvollständig. Passwort und Schlüsselname müssen gesetzt sein."
    else -> null
}

android {
    namespace = "de.nova.player"
    compileSdk = 34

    defaultConfig {
        applicationId = "de.nova.player"
        // Fire OS 5 (Fire TV Stick 2. Gen) is Android 5.1.
        minSdk = 22
        targetSdk = 34
        // The release workflow passes the version from the git tag.
        // The version code comes from the version name, never from a counter.
        val appVersionName = (project.findProperty("VER_NAME") as String?) ?: "0.9.104"
        versionName = appVersionName
        versionCode = versionCodeOf(appVersionName)
        // Leer → „Client-ID fehlt“ in der UI; Werte ohne Codeänderung konfigurierbar.
        // MDBList ist öffentlich, kein Secret; eigene API-Schlüssel gehen weiterhin.
        buildConfigField("String", "MDBLIST_CLIENT_ID", quoteBuildConfig(mdbListClientId))
        buildConfigField("String", "SIMKL_CLIENT_ID", quoteBuildConfig(simklClientId))
        buildConfigField("String", "MAL_CLIENT_ID", quoteBuildConfig(malClientId))
        buildConfigField("String", "MAL_REDIRECT_URI", "\"nova://oauth/mal\"")
    }

    signingConfigs {
        create("ci") {
            if (signingProblem == null) {
                storeFile = signingKeyFile
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // R8 removes unused code and resources and shrinks the APK.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Never fall back to the debug key: an update needs the same signature.
            signingConfig = signingConfigs.getByName("ci")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        // Library updates are checked on purpose, not on every lint run.
        disable += "GradleDependency"
    }
}

// Stop a release build before it starts when the key is missing. Debug builds
// and tests do not need the key.
if (signingProblem != null) {
    val problem = signingProblem
    tasks.configureEach {
        if (name == "preReleaseBuild" || name == "validateSigningRelease" ||
            name.startsWith("packageRelease") || name.startsWith("bundleRelease")
        ) {
            doFirst { throw GradleException(problem) }
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.core:core-ktx:1.13.1")
    // Installs the Baseline Profile also when the APK comes from GitHub.
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")

    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-urlconnection:4.12.0")
    implementation("org.jsoup:jsoup:1.17.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.3.1")
    // Media session and lock-screen controls on phones.
    implementation("androidx.media:media:1.7.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
