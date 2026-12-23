import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// De sleutel staat nooit in de broncode. Zonder signing.properties bouwt de app ongetekend.
val signing = Properties().apply {
    rootProject.file("signing.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "app.foldervision.tablet"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "app.foldervision.tablet"
        minSdk = 31
        targetSdk = 36
        // GitHub Actions geeft elke build een hoger nummer, zodat ze over de vorige heen installeert.
        val build = providers.gradleProperty("buildNumber").orNull?.toInt()
        versionCode = 300 + (build ?: 0)
        versionName = if (build == null) "0.3" else "0.3.$build"
    }

    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("password")
            keyAlias = signing.getProperty("alias")
            keyPassword = signing.getProperty("password")
        }
    }

    buildTypes {
        release { signingConfig = signingConfigs.findByName("release") }
    }

    buildFeatures { compose = true }

    // De lijst met bibliotheken in de APK is versleuteld voor Google; die laten we weg.
    dependenciesInfo { includeInApk = false; includeInBundle = false }

    testOptions.unitTests {
        isIncludeAndroidResources = true
        all { it.maxHeapSize = "2g" }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.exifinterface)
    implementation(libs.kotlinx.serialization)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.video)
    implementation(libs.telephoto)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test)
    debugImplementation(libs.compose.ui.test.manifest)
}
