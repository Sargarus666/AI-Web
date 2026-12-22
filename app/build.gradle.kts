plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("androidx.baselineprofile")
}
baselineProfile {
    mergeIntoMain = true
    automaticGenerationDuringBuild = false
}

android {
    namespace = "com.sargarus.aiweb"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.sargarus.aiweb"
        minSdk = 23
        targetSdk = 35
        versionCode = 11
        versionName = "1.1"
    }
    val releaseStorePath = System.getenv("AIWEB_KEYSTORE_PATH")
    val releaseStorePassword = System.getenv("AIWEB_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("AIWEB_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("AIWEB_KEY_PASSWORD")
    val releaseSigningConfigured = listOf(
        releaseStorePath, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
    ).all { !it.isNullOrBlank() }

    signingConfigs {
        create("release") {
            // Keep lint and unit-test tasks runnable without release secrets.
            // CI validates all values before assembling the release APK.
            if (releaseSigningConfigured) {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }
    buildTypes {
        getByName("release") {
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
dependencies {
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.webkit:webkit:1.15.0")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    baselineProfile(project(":baselineprofile"))
    testImplementation("junit:junit:4.13.2")
}
