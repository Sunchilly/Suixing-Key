plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val rootDir2 = rootProject.projectDir.parentFile            // 仓库根 Suixing-Key
val keystoreFile = File(rootDir2, "local/signing/carctrl.jks")

android {
    namespace = "com.changan.carctrl"
    compileSdk = 37
    buildToolsVersion = "37.0.0"
    ndkVersion = "27.3.13750724"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    defaultConfig {
        applicationId = "com.changan.carctrl"
        minSdk = 26
        targetSdk = 37
        versionCode = 152
        versionName = "5.2.6"

        // 只发 arm64：CyWall 原生库仅有 arm64 版本，混入其它 ABI 会装不上
        ndk { abiFilters += listOf("arm64-v8a") }

        externalNativeBuild {
            cmake {
                abiFilters += listOf("arm64-v8a")
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }

    // assets 来自 web/ 与 local，原生 so 来自 local/native/libs
    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/java", "src/main/kotlin")
            jniLibs.srcDirs("src/main/libs")
            assets.srcDirs("src/main/assets")
        }
    }

    signingConfigs {
        create("carctrl") {
            storeFile = keystoreFile
            storePassword = "123456"
            keyAlias = "carctrl"
            keyPassword = "123456"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("carctrl")
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // CyWall 原生库需要解压到 lib 目录加载，等价于旧版 manifest 的 extractNativeLibs=true
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("META-INF/*", "META-INF/**")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
}

