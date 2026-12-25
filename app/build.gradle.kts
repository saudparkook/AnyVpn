import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// The SDK of this machine has no NDK, so local.properties may name one
// elsewhere (myvpn.ndk.path). Without it, Gradle uses ndkVersion as usual.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.tools.myvpnopen"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    ndkVersion = "25.1.8937393"
    localProperties.getProperty("myvpn.ndk.path")?.let { ndkPath = it }

    defaultConfig {
        applicationId = "com.tools.myvpnopen"
        minSdk = 24
        targetSdk = 36
        versionCode = 6
        versionName = "2.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_static"
                // The core is unusably large and slow without optimisation.
                arguments += "-DCMAKE_BUILD_TYPE=RelWithDebInfo"
            }
        }
    }

    buildFeatures {
        aidl = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    // 29 MB of address lists, only for hand-written rules like "geosite:...".
    androidResources {
        ignoreAssetsPatterns += listOf("!geoip.dat", "!geosite.dat")
    }
    // Compressed libraries: the Xray core alone is 35 MB for each kind of phone.
    packaging {
        jniLibs.useLegacyPackaging = true
    }
    // The fake SSTP server is used on the computer and on the phone.
    sourceSets {
        getByName("test").java.directories.add("src/sharedTest/java")
        getByName("androidTest").java.directories.add("src/sharedTest/java")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.material)
    // Xray core 26.12.22: github.com/2dust/AndroidLibXrayLite, SHA-256
    // 6dd2e2a0d7a07713790b96109020667594db920153c5a0e924a7dbfa166330e0
    implementation(files("libs/libv2ray.aar"))
    implementation(libs.zxing.embedded)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}