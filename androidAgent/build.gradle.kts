import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = "pc.agent"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    defaultConfig {
        applicationId = "pc.agent"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = 3
        versionName = "0.2.0"
    }

    val keystorePath = providers.environmentVariable("PC_KEYSTORE_FILE")
        .orElse(providers.gradleProperty("pcKeystoreFile"))
        .orNull
        ?.takeIf { it.isNotBlank() }
    val keystorePassword = providers.environmentVariable("PC_KEYSTORE_PASSWORD")
        .orElse(providers.gradleProperty("pcKeystorePassword"))
        .orNull
        ?.takeIf { it.isNotBlank() }
    val keyAliasValue = providers.environmentVariable("PC_KEY_ALIAS")
        .orElse(providers.gradleProperty("pcKeyAlias"))
        .orNull
        ?.takeIf { it.isNotBlank() }
    val keyPasswordValue = providers.environmentVariable("PC_KEY_PASSWORD")
        .orElse(providers.gradleProperty("pcKeyPassword"))
        .orNull
        ?.takeIf { it.isNotBlank() }
    val keystoreFileObj = keystorePath?.let { file(it) }
    val releaseKeystoreReady = keystoreFileObj != null &&
        keystoreFileObj.isFile &&
        keystorePassword != null &&
        keyAliasValue != null &&
        keyPasswordValue != null

    signingConfigs {
        create("release") {
            // 僅當環境變數齊備且 keystore 檔案存在時配置；缺少任一項則整組跳過
            if (releaseKeystoreReady) {
                storeFile = keystoreFileObj
                storePassword = keystorePassword
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 本地/CI 無金鑰時 fallback 至 debug 簽章，正式發佈由 release.yml 的 apksigner 紅線驗證把關
            signingConfig = if (releaseKeystoreReady) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":agentService"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.window)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.ktor.client.websockets)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.zxing.android.embedded)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}
