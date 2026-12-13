plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "org.graphiks.hellowgpu4k.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "org.graphiks.hellowgpu4k.app"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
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
    implementation(project(":"))
    implementation(libs.kotlinx.coroutines.android)
    // The library's androidMain holds the wgpu4k toolkit as implementation-only; a host app
    // that touches the toolkit's surface view directly must redeclare it (like the hosts do).
    implementation(libs.wgpu4k.webgpu.toolkit)
}
