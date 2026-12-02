plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":desktop:core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.jna)
    implementation(libs.jna.platform)
    implementation(libs.zxing.javase)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "pc.app.MainKt"

        nativeDistributions {
            packageName = "PhantomControl"
            // 與 tag 版號、CHANGELOG 段落同步
            packageVersion = "0.1.1"
            description = "PhantomControl - cross-device Android and Windows control and telemetry hub"
            vendor = "PhantomControl"

            windows {
                // 永久沿用，發佈後不得更換
                upgradeUuid = "8fca502b-6867-4f33-b6d5-98cf2b8ea128"
                iconFile.set(project.file("src/main/resources/icons/phantomcontrol.ico"))
            }
        }
    }
}
