plugins {
    id("com.android.application")
}

android {
    // The package of yuris-kernel's game screen, which the engine library's
    // JNI functions are bound to (org.yuris.kernel.NativeHost).
    namespace = "org.yuris.kernel"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.zxianyap142857.pcplay.yuris"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-pcplay1"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            // Removes Log.v/d/i calls; class names stay (the engine library
            // calls into them by name).
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs.useLegacyPackaging = false
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core:1.15.0")
    implementation("com.google.android.material:material:1.12.0")
}
