import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    id("maven-publish")
}

android {
    namespace = "io.github.x1ao1uo.appupdate"
    // 库用到的最高 API 是 34（PackageInstaller.STATUS_FAILURE_TIMEOUT，常量编译期内联）；它同时是 AAR metadata 的 minCompileSdk
    compileSdk = 34

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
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

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    explicitApi()
    // Robolectric 钉在 SDK 37（src/test/resources/robolectric.properties）需要 Java 21；-Xjdk-release=17 保证不调用 17 以上 JDK API
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockwebserver)
}

// JitPack 实际坐标：com.github.x1ao1uo:android-appupdate:<tag>（JitPack 会把下面两项折叠成这个坐标）
afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = "com.github.x1ao1uo.android-appupdate"
                artifactId = "appupdate"
                version = project.findProperty("libVersion") as String? ?: "0.1.0"
                pom {
                    name.set("android-appupdate")
                    description.set(
                        "Minimal Android in-app update library: DownloadManager + PackageInstaller, official APIs only.",
                    )
                    url.set("https://github.com/x1ao1uo/android-appupdate")
                    licenses {
                        license {
                            name.set("The Apache License, Version 2.0")
                            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        }
                    }
                    developers {
                        developer {
                            id.set("x1ao1uo")
                            name.set("x1ao1uo")
                            url.set("https://github.com/x1ao1uo")
                        }
                    }
                    scm {
                        url.set("https://github.com/x1ao1uo/android-appupdate")
                        connection.set("scm:git:https://github.com/x1ao1uo/android-appupdate.git")
                        developerConnection.set("scm:git:ssh://git@github.com/x1ao1uo/android-appupdate.git")
                    }
                }
            }
        }
    }
}
