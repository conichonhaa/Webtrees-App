plugins {
    id("com.android.application")
}

android {
    namespace = "com.genealogie.webtrees"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.votredomaine.webtrees"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            val alias        = System.getenv("KEY_ALIAS")
            val keyPass      = System.getenv("KEY_PASSWORD")
            val storePass    = System.getenv("STORE_PASSWORD")
            if (keystorePath != null && alias != null && keyPass != null && storePass != null) {
                storeFile     = file(keystorePath)
                keyAlias      = alias
                keyPassword   = keyPass
                storePassword = storePass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            val signingConfig = signingConfigs.findByName("release")
            if (signingConfig?.storeFile != null) {
                this.signingConfig = signingConfig
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.webkit:webkit:1.9.0")
    implementation("androidx.viewpager2:viewpager2:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
}

