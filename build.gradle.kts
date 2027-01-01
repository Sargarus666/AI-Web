plugins {
    id("com.android.application") version "8.9.1" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("com.android.test") version "8.9.1" apply false
    id("androidx.baselineprofile") version "1.4.1" apply false
}

allprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin" &&
                requested.name in setOf("kotlin-stdlib", "kotlin-stdlib-jdk7", "kotlin-stdlib-jdk8")) {
                useVersion("2.0.21")
                because("Keep runtime stdlib metadata aligned with the Kotlin 2.0.21 compiler used by this experimental branch")
            }
        }
    }
}
