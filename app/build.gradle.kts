plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.regeona.tasks"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.regeona.tasks"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    signingConfigs {
        create("regeona") {
            storeFile = rootProject.file("keystore/regeona.jks")
            storePassword = System.getenv("KS_PASS") ?: "regeona-tasks"
            keyAlias = "regeona"
            keyPassword = System.getenv("KS_PASS") ?: "regeona-tasks"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("regeona")
        }
        getByName("debug") {
            signingConfig = signingConfigs.getByName("regeona")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
}
