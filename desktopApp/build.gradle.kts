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
    implementation(libs.jna)
    implementation(libs.jna.platform)
    testImplementation(libs.kotlin.test)
}

compose.desktop {
    application {
        mainClass = "dev.filippo.groove.desktop.MainKt"
        val appVersion = "0.2.0"
        // Shown under Settings → About; the macOS package below needs its own 1.x number.
        jvmArgs("-Dgroove.version=$appVersion")
        buildTypes.release.proguard {
            version.set("7.10.0")
            configurationFiles.from(project.file("rules.pro"))
            obfuscate.set(false)
            optimize.set(false)
        }
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "Groove"
            packageVersion = appVersion
            licenseFile.set(rootProject.file("LICENSE"))
            // The Windows workflow drops libmpv-2.dll into build/mpv/windows before packaging
            appResourcesRootDir.set(layout.buildDirectory.dir("mpv"))
            modules("java.naming", "java.net.http", "jdk.unsupported", "jdk.crypto.ec")
            macOS {
                // jpackage on macOS rejects a 0.x version; the desktop build is only used on the Mac for testing
                packageVersion = "1.0.0"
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
