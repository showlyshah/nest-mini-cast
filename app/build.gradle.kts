plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.powerwizardlabz.nestminicast"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.powerwizardlabz.nestminicast"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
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
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("com.google.android.material:material:1.13.0")
    implementation("com.google.android.gms:play-services-cast-framework:23.0.0")
    // Prevent transitive beta MediaRouter metadata from requiring AGP 9.1 / API 37.
    implementation("androidx.mediarouter:mediarouter:1.8.1") {
        version { strictly("1.8.1") }
    }
    implementation("org.nanohttpd:nanohttpd:2.3.1")
}
