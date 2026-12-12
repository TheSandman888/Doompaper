import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.vagosolutions.doomwallpaper"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aistudio.doomwallpaper.vxqmpz"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            val keystoreProps = Properties().apply {
                listOf(
                    file("${rootDir}/keystore.properties"),
                    file("${rootDir}/key.properties"),
                    file("${rootDir}/signing.properties"),
                    file("${rootDir}/release.properties"),
                    file("${projectDir}/keystore.properties")
                ).forEach { propsFile ->
                    if (propsFile.exists()) {
                        propsFile.inputStream().use { load(it) }
                    }
                }
            }
            fun propOrEnv(vararg keys: String): String? {
                for (k in keys) {
                    val fromProps = keystoreProps.getProperty(k)?.takeIf { it.isNotBlank() }
                    if (fromProps != null) return fromProps
                    val fromGradle = project.findProperty(k)?.toString()?.takeIf { it.isNotBlank() }
                    if (fromGradle != null) return fromGradle
                    val fromEnv = System.getenv(k)?.takeIf { it.isNotBlank() }
                    if (fromEnv != null) return fromEnv
                }
                return null
            }

            val configuredStore = propOrEnv(
                "RELEASE_STORE_FILE",
                "RELEASE_KEYSTORE_FILE",
                "RELEASE_KEYSTORE_PATH",
                "KEYSTORE_FILE",
                "KEYSTORE_PATH",
                "ANDROID_KEYSTORE_FILE",
                "ANDROID_KEYSTORE_PATH",
                "UPLOAD_KEYSTORE_FILE",
                "UPLOAD_KEYSTORE_PATH",
                "UPLOAD_STORE_FILE",
                "SIGNING_KEYSTORE_FILE",
                "SIGNING_KEYSTORE_PATH",
                "SIGNING_STORE_FILE",
                "STORE_FILE",
                "storeFile",
                "keystoreFile",
                "keystorePath",
                "releaseStoreFile"
            )
            val resolvedFile = when {
                configuredStore != null -> {
                    val direct = file(configuredStore)
                    val fromRoot = rootProject.file(configuredStore)
                    when {
                        direct.exists() -> direct
                        fromRoot.exists() -> fromRoot
                        else -> fromRoot
                    }
                }
                file("${rootDir}/release.keystore").exists() -> file("${rootDir}/release.keystore")
                file("${rootDir}/release.jks").exists() -> file("${rootDir}/release.jks")
                file("${rootDir}/upload.keystore").exists() -> file("${rootDir}/upload.keystore")
                file("${rootDir}/keystore.jks").exists() -> file("${rootDir}/keystore.jks")
                file("${projectDir}/release.keystore").exists() -> file("${projectDir}/release.keystore")
                else -> null
            }
            if (resolvedFile != null && resolvedFile.exists()) {
                val resolvedStorePassword = propOrEnv(
                    "RELEASE_STORE_PASSWORD",
                    "RELEASE_KEYSTORE_PASSWORD",
                    "KEYSTORE_PASSWORD",
                    "ANDROID_KEYSTORE_PASSWORD",
                    "UPLOAD_KEYSTORE_PASSWORD",
                    "UPLOAD_STORE_PASSWORD",
                    "SIGNING_STORE_PASSWORD",
                    "SIGNING_KEYSTORE_PASSWORD",
                    "STORE_PASSWORD",
                    "storePassword",
                    "keystorePassword",
                    "releaseStorePassword"
                ) ?: ""
                val resolvedKeyAlias = propOrEnv(
                    "RELEASE_KEY_ALIAS",
                    "RELEASE_KEYSTORE_ALIAS",
                    "KEY_ALIAS",
                    "KEYSTORE_ALIAS",
                    "ANDROID_KEY_ALIAS",
                    "UPLOAD_KEY_ALIAS",
                    "SIGNING_KEY_ALIAS",
                    "keyAlias",
                    "releaseKeyAlias"
                ) ?: ""
                val resolvedKeyPassword = propOrEnv(
                    "RELEASE_KEY_PASSWORD",
                    "KEY_PASSWORD",
                    "ANDROID_KEY_PASSWORD",
                    "UPLOAD_KEY_PASSWORD",
                    "SIGNING_KEY_PASSWORD",
                    "keyPassword",
                    "releaseKeyPassword"
                ) ?: resolvedStorePassword

                storeFile = resolvedFile
                storePassword = resolvedStorePassword
                keyAlias = resolvedKeyAlias
                keyPassword = resolvedKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    androidResources {
        noCompress += listOf("tflite", "wad")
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
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.litert)
    implementation(libs.litert.gpu)
}
