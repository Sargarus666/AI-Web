plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.sargarus.aiweb"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.sargarus.aiweb"
        minSdk = 23
        targetSdk = 35
        versionCode = 9
        versionName = "1.4"
    }
    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("AIWEB_KEYSTORE_PATH")
                ?: error("AIWEB_KEYSTORE_PATH is not configured")
            storeFile = file(keystorePath)
            storePassword = System.getenv("AIWEB_KEYSTORE_PASSWORD")
                ?: error("AIWEB_KEYSTORE_PASSWORD is not configured")
            keyAlias = System.getenv("AIWEB_KEY_ALIAS")
                ?: error("AIWEB_KEY_ALIAS is not configured")
            keyPassword = System.getenv("AIWEB_KEY_PASSWORD")
                ?: error("AIWEB_KEY_PASSWORD is not configured")
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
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
    testImplementation("junit:junit:4.13.2")
}
