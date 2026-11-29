plugins {
    id("com.android.application")
}

val buildNum = (System.getenv("BUILD_NUM") ?: "1").toInt()

android {
    namespace = "com.tnaveenrohini.raagam"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tnaveenrohini.raagam"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNum
        versionName = "1.0.$buildNum"
    }

    // Fixed key so every new APK installs over the old one (updates keep your songs).
    signingConfigs {
        create("raagam") {
            storeFile = file("raagam.jks")
            storePassword = "raagam123"
            keyAlias = "raagam"
            keyPassword = "raagam123"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("raagam") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("raagam")
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
