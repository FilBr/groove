plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "dev.filippo.groove.android"
    compileSdk = 37
    // Pass -PplayStore=true for Google Play builds (omits Android Auto lyrics to comply with Car App guidelines).
    val playStoreBuild = providers.gradleProperty("playStore").map { it.toBoolean() }.getOrElse(false)

    defaultConfig {
        applicationId = "dev.filippo.groove"
        minSdk = 26
        targetSdk = 36
        versionCode = 8
        versionName = "0.3.0"
        buildConfigField("boolean", "CAR_LYRICS_ENABLED", (!playStoreBuild).toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Personal sideload build: signed with the local debug key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(project(":ui"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.mediarouter)
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
}
