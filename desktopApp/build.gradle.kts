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
        mainClass = "dev.filippo.navi.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "NaviPlayer"
            packageVersion = "1.0.0"
            modules("java.naming", "java.net.http", "jdk.unsupported")
            macOS {
                bundleID = "dev.filippo.naviplayer"
            }
            windows {
                menu = true
                shortcut = true
                upgradeUuid = "6f1b0f0e-3c0a-4c55-9a7e-2d5b8e7f4a11"
            }
        }
    }
}
