import com.github.triplet.gradle.androidpublisher.ReleaseStatus
import java.util.Properties

plugins {
    id("com.iniquity.android.app")
    alias(libs.plugins.triplet.play)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

val localPropertiesFile = rootProject.file("local.properties")
val localProperties = Properties().apply {
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}

val playLicenseKeyBase64: String = (
    localProperties.getProperty("PLAY_LICENSE_KEY_BASE64")
        ?: localProperties.getProperty("playLicenseKeyBase64")
        ?: System.getenv("PLAY_LICENSE_KEY_BASE64")
        ?: ""
).trim()

android {
    namespace = "com.iniquity.leantorrent"
    ndkVersion = "28.0.13004108"

    defaultConfig {
        applicationId = "com.iniquity.leantorrent"
        versionCode = 25
        versionName = "1.3.2"

        buildConfigField(
            "String",
            "PLAY_LICENSE_KEY_BASE64",
            "\"${playLicenseKeyBase64.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        )

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                val storeFilePath = keystoreProperties.getProperty("storeFile")
                if (!storeFilePath.isNullOrBlank()) {
                    storeFile = rootProject.file(storeFilePath)
                }
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

play {
    val localPropsFile = rootProject.file("local.properties")
    val localProps = Properties().apply {
        if (localPropsFile.exists()) {
            localPropsFile.inputStream().use { load(it) }
        }
    }
    val credsPath = System.getenv("PLAY_SERVICE_ACCOUNT_JSON")
        ?: localProps.getProperty("playServiceAccountJson")
        ?: keystoreProperties.getProperty("playServiceAccountJson")
    if (!credsPath.isNullOrBlank() && file(credsPath).exists()) {
        serviceAccountCredentials.set(file(credsPath))
    }
    track.set("internal")
    releaseStatus.set(ReleaseStatus.COMPLETED)
}

gradle.taskGraph.whenReady {
    val isReleasePackageTask = allTasks.any { task ->
        task.path == ":app:assembleRelease" || task.path == ":app:bundleRelease"
    }
    if (isReleasePackageTask && playLicenseKeyBase64.isBlank()) {
        throw GradleException(
            "PLAY_LICENSE_KEY_BASE64 is required for release builds. " +
                "Set PLAY_LICENSE_KEY_BASE64 in local.properties or as an environment variable."
        )
    }
}

dependencies {
    implementation(libs.iniquity.core.i18n)
    implementation(libs.iniquity.core.ui)
    implementation(libs.iniquity.core.billing)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.play.billing.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.libtorrent4j)
    implementation(libs.libtorrent4j.android.arm64)

    testImplementation(libs.junit)
}
