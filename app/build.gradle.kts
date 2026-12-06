plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
val keystorePath: String? = System.getenv("FAVSCORE_KEYSTORE")

android {
    namespace = "com.fbmeylis.favscore"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.fbmeylis.favscore"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    signingConfigs {
        create("release") {
            storeFile = file(keystorePath ?: "../favscore.jks")
            storePassword = System.getenv("FAVSCORE_STORE_PASSWORD") ?: "favscore"
            keyAlias = "favscore"
            keyPassword = System.getenv("FAVSCORE_STORE_PASSWORD") ?: "favscore"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
    implementation("androidx.work:work-runtime:2.9.1")
}
