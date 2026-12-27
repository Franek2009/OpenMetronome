plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    // The Android app consumes the plain JVM library. No Android APIs in this module.
    jvmToolchain(21)
    jvm()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
