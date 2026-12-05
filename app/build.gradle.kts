import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing, kept out of the repository: the properties file named by
// RADIO_KEYSTORE_PROPERTIES, else ~/.radio/keystore.properties. Its storeFile is relative to
// that file. Without one, the release build stays unsigned.
val keystorePropsFile = listOfNotNull(
    System.getenv("RADIO_KEYSTORE_PROPERTIES")?.let(::File),
    File(System.getProperty("user.home"), ".radio/keystore.properties"),
).firstOrNull { it.isFile }
val keystoreProps = Properties().apply {
    keystorePropsFile?.inputStream()?.use { load(it) }
}

android {
    namespace = "io.github.usernamealreadytakensht.radio"
    compileSdk {
        // Compose 1.13 (BOM 2026.11) needs the 37.1 APIs.
        version = release(37) { minorApiLevel = 1 }
    }

    // The key's driver (src/main/cpp): libusb and librtlsdr, built here from their sources.
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.usernamealreadytakensht.radio"
        minSdk = 24
        targetSdk = 37
        ndk {
            // Phones, and x86_64 for the emulator.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        versionCode = 10
        versionName = "0.1.9"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = keystorePropsFile!!.parentFile.resolve(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8: code and resource shrinking (the debug variant stays unoptimised).
            optimization {
                enable = true
            }
            if (keystoreProps.isNotEmpty()) signingConfig = signingConfigs.getByName("release")
            vcsInfo.include = false
        }
    }
    // No Google-encrypted dependency metadata in the signing block (F-Droid rejects the opaque blob).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
