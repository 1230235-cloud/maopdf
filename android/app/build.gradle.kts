import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun sanitizeBuildConfigString(raw: String): String =
    "\"" + raw.trim().replace("\\", "\\\\").replace("\"", "\\\"") + "\""

val supabaseUrl = localProps.getProperty("SUPABASE_URL", "https://ospulpefcwbovfhmuwla.supabase.co")
val supabaseAnonKey = localProps.getProperty("SUPABASE_ANON_KEY", "")

// Change only appVersionName when publishing an update (e.g. "1.0.5" -> versionCode 10005)
val appVersionName = "1.0.5"

fun computeSemverCode(version: String): Int {
    val parts = version.trim().removePrefix("v").split(".")
    val major = parts.getOrNull(0)?.toIntOrNull() ?: 1
    val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
    return major * 10000 + minor * 100 + patch
}

android {
    namespace = "com.bookshelf.reader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bookshelf.reader"
        minSdk = 26
        targetSdk = 35
        versionCode = computeSemverCode(appVersionName)
        versionName = appVersionName

        buildConfigField("String", "SUPABASE_URL", sanitizeBuildConfigString(supabaseUrl))
        buildConfigField("String", "SUPABASE_ANON_KEY", sanitizeBuildConfigString(supabaseAnonKey))
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.pdfbox.android)
}
