plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ktlint)
}

// Release version from the tag (CI: FAROUK_VERSION=1.2.3); versionCode grows
// with it (1.2.3 -> 10203), as Android and Obtainium require.
val faroukVersion = System.getenv("FAROUK_VERSION")?.removePrefix("v")?.takeIf { it.isNotBlank() } ?: "0.1.0"
val faroukVersionCode =
    faroukVersion
        .split(".")
        .map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        .let { (it + listOf(0, 0, 0)).take(3) }
        .let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }

android {
    namespace = "io.github.vincpad.farouk"
    // Latest stable platform (37.2): recent AndroidX libraries need 37.1+.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.vincpad.farouk"
        minSdk = 26
        targetSdk = 37
        versionCode = faroukVersionCode
        versionName = faroukVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release key from the environment (CI secrets); never in the repository.
    val keystore = System.getenv("FAROUK_KEYSTORE_FILE")
    signingConfigs {
        if (keystore != null) {
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("FAROUK_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FAROUK_KEY_ALIAS")
                keyPassword = System.getenv("FAROUK_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // The dev stack (make dev) seen from the emulator, with its seed
            // account (make seed) prefilled on the login screen.
            buildConfigField("String", "DEFAULT_SERVER", "\"http://10.0.2.2:8090\"")
            buildConfigField("String", "DEV_EMAIL", "\"alice@example.com\"")
            buildConfigField("String", "DEV_PASSWORD", "\"password123\"")
        }
        release {
            // The APK is public (GitHub releases): no server address in it, the
            // user types theirs once at login.
            buildConfigField("String", "DEFAULT_SERVER", "\"https://\"")
            buildConfigField("String", "DEV_EMAIL", "\"\"")
            buildConfigField("String", "DEV_PASSWORD", "\"\"")
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Release code (R8) against the dev stack, signed with the debug key and
        // installed next to the debug app: checks minification end to end.
        create("staging") {
            initWith(getByName("release"))
            applicationIdSuffix = ".staging"
            versionNameSuffix = "-staging"
            buildConfigField("String", "DEFAULT_SERVER", "\"http://10.0.2.2:8090\"")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // Shared cases (fractional indexing, recurrence) are read by unit tests.
    sourceSets["test"].resources.directories.add("../../shared/fixtures")
    // Room schemas for the migration tests (MigrationTestHelper under
    // Robolectric reads the app's assets): debug only, not in the release APK.
    sourceSets["debug"].assets.directories.add("$projectDir/schemas")
}

kotlin {
    jvmToolchain(21)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.datastore.preferences)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.unifiedpush.connector)
    implementation(libs.glance.appwidget)
    implementation(libs.androidx.exifinterface)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.lib.recur)

    testImplementation(libs.junit)
    testImplementation(libs.glance.appwidget.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.room.testing)
    testImplementation(libs.work.testing)
    testImplementation(libs.androidx.test.ext.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.work.testing)
}
