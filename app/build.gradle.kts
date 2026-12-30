plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.probrush.studio"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.probrush.studio"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    // One fixed signing key for every build (local and GitHub Actions), so a new APK
    // always installs over the previous one without uninstalling.
    // Keystore: app/keystore/probrush.jks (PKCS12), alias probrushkey, password android123.
    signingConfigs {
        getByName("debug") {
            storeFile = file("keystore/probrush.jks")
            storePassword = "android123"
            keyAlias = "probrushkey"
            keyPassword = "android123"
            storeType = "PKCS12"
        }
        create("release") {
            storeFile = file("keystore/probrush.jks")
            storePassword = "android123"
            keyAlias = "probrushkey"
            keyPassword = "android123"
            storeType = "PKCS12"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            signingConfig = signingConfigs.getByName("release")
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
}

dependencies {
    // The engine itself uses only the Android framework (android.opengl.GLES30,
    // GLSurfaceView) and the Kotlin stdlib. androidx.activity is the single support
    // library, needed for OnBackPressedDispatcher / OnBackPressedCallback.
    implementation("androidx.activity:activity:1.9.0")
    // Physics-based spring animations (ProcreateSpringAnimator).
    implementation("androidx.dynamicanimation:dynamicanimation-ktx:1.0.0")
}
