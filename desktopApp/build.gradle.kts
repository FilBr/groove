import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":ui"))
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
    implementation(libs.vlcj)
}

compose.desktop {
    application {
        mainClass = "dev.filippo.groove.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "Groove"
            packageVersion = "1.0.0"
            modules("java.naming", "java.net.http", "jdk.unsupported")
            macOS {
                bundleID = "dev.filippo.groove"
                iconFile.set(rootProject.file("macApp/AppIcon.icns"))
            }
            windows {
                iconFile.set(rootProject.file("icons/groove.ico"))
                menu = true
                shortcut = true
                upgradeUuid = "6f1b0f0e-3c0a-4c55-9a7e-2d5b8e7f4a11"
            }
        }
    }
}
