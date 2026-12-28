import java.security.SecureRandom
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// The SDK of this machine has no NDK, so local.properties may name one
// elsewhere (myvpn.ndk.path). Without it, Gradle uses ndkVersion as usual.
val localProperties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// The secret that hermit configurations are sealed with. It must never be in git, and it must
// never change: apps built with another one cannot open the configurations sold before.
val hermitFile = rootProject.file("hermit.properties")
if (!hermitFile.exists()) {
    val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
    hermitFile.writeText("# Secret of the hermit configurations. Back it up; never publish or change it.\n" +
            "hermit.key=" + key.joinToString("") { "%02x".format(it) } + "\n")
    logger.warn("hermit.properties was missing; a new secret was made. Back it up.")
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
        versionCode = 9
        versionName = "2.6.1"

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
        // Libraries bring some 80 languages.
        localeFilters += listOf("en", "fa", "de", "ar")
        ignoreAssetsPatterns += listOf("!geoip.dat", "!geosite.dat")
    }
    // The language is chosen in the app, so Google Play must deliver all of them.
    bundle {
        language {
            enableSplit = false
        }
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