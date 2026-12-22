import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.x1ao1uo.appupdate.sample"
    // 钉在库的最低门槛上：sample 能编过 = 消费方 compileSdk 34 一定引得进来
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.x1ao1uo.appupdate.sample"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}

kotlin {
    // Robolectric 跑 SDK 37 需要 Java 21；-Xjdk-release=17 保证不调用 17 以上 JDK API
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

dependencies {
    implementation(project(":appupdate"))
}
