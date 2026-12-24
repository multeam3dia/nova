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

android {
    namespace = "de.nova.player"
    compileSdk = 34

    defaultConfig {
        applicationId = "de.nova.player"
        // Fire OS 5 (Fire TV Stick 2. Gen) is Android 5.1.
        minSdk = 22
        targetSdk = 34
        // The release workflow passes the version from the git tag.
        versionCode = (project.findProperty("VER_CODE") as String?)?.toIntOrNull() ?: 104
        versionName = (project.findProperty("VER_NAME") as String?) ?: "0.9.95"
        // Leer → „Client-ID fehlt“ in der UI; Werte ohne Codeänderung konfigurierbar.
        // MDBList ist öffentlich, kein Secret; eigene API-Schlüssel gehen weiterhin.
        buildConfigField("String", "MDBLIST_CLIENT_ID", quoteBuildConfig(mdbListClientId))
        buildConfigField("String", "SIMKL_CLIENT_ID", quoteBuildConfig(simklClientId))
        buildConfigField("String", "MAL_CLIENT_ID", quoteBuildConfig(malClientId))
        buildConfigField("String", "MAL_REDIRECT_URI", "\"nova://oauth/mal\"")
    }

    // A fixed key is needed: Android installs an update only from the same key.
    // The key lives in signing/nova.jks so that every build has the same signature.
    signingConfigs {
        create("ci") {
            val propsFile = rootProject.file("signing/keystore.properties")
            if (propsFile.exists()) {
                val props = Properties().apply {
                    propsFile.inputStream().use { load(it) }
                }
                val keyFile = rootProject.file(props.getProperty("storeFile"))
                if (keyFile.exists()) {
                    storeFile = keyFile
                    storePassword = props.getProperty("storePassword")
                    keyAlias = props.getProperty("keyAlias")
                    keyPassword = props.getProperty("keyPassword")
                }
            } else {
                val path = System.getenv("KEYSTORE_FILE")
                if (!path.isNullOrBlank() && file(path).exists()) {
                    storeFile = file(path)
                    storePassword = System.getenv("KEYSTORE_PASSWORD")
                    keyAlias = System.getenv("KEY_ALIAS")
                    keyPassword = System.getenv("KEY_PASSWORD")
                }
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ci")
                .takeIf { it.storeFile != null }
                ?: signingConfigs.getByName("debug")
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

    debugImplementation("androidx.compose.ui:ui-tooling")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}
