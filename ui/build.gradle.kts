plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(21)

    android {
        namespace = "dev.filippo.groove.ui"
        compileSdk = 37
        minSdk = 26
        androidResources { enable = true }
    }
    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.ui)
            api(libs.compose.material3)
            api(libs.compose.icons)
            implementation(libs.compose.resources)
            implementation(libs.haze)
            implementation(libs.haze.blur)
            api(project(":core"))
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor)
        }
        named("desktopTest") {
            dependencies {
                implementation(libs.kotlin.test)
                implementation(compose.desktop.currentOs)
                implementation(libs.serialization.json)
            }
        }
    }
}

compose.resources {
    packageOfResClass = "dev.filippo.groove.ui.res"
}

tasks.withType<Test>().configureEach {
    systemProperty("java.awt.headless", "true")
    systemProperty("skiko.renderApi", "SOFTWARE")
}
