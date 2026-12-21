plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "fr.jbp.grossestetes"
    compileSdk = 35

    defaultConfig {
        applicationId = "fr.jbp.grossestetes"
        minSdk = 26          // Android 8.0 et plus
        targetSdk = 34
        versionCode = 7
        versionName = "0.6.1"
    }

    // Signature fixe : chaque nouvelle version s'installe par-dessus la précédente
    // (positions d'écoute et téléchargements conservés).
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    implementation("androidx.core:core-ktx:1.15.0")
    // Lecteur audio + contrôles écran verrouillé / Bluetooth / notification
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    // Téléchargement automatique en arrière-plan
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.google.guava:guava:33.3.1-android")
}
