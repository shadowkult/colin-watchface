plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.sprawl.colin.terminal"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sprawl.colin.terminal"
        minSdk = 30
        targetSdk = 34
        versionCode = 2
        versionName = "5.2-V2-COMMS"
    }

    // One committed sideload key: CI must not mint a new one per run, or no update
    // can ever install over the previous build (INSTALL_FAILED_UPDATE_INCOMPATIBLE).
    signingConfigs {
        create("colinDebug") {
            storeFile = file("../keystore/colin-debug.p12")
            storeType = "PKCS12"
            storePassword = "colindebug"
            keyAlias = "colindebug"
            keyPassword = "colindebug"
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("colinDebug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.wear:wear:1.3.0")
    // AmbientModeSupport attaches to a FragmentActivity, so the face needs
    // the fragment runtime explicitly rather than leaning on a transitive dep.
    implementation("androidx.fragment:fragment:1.6.2")
    // Zero bloated third-party SDKs to guarantee sub-45s cloud compilation
}
