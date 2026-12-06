plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.switchboard.gboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.switchboard.gboard"
        minSdk = 26
        targetSdk = 35
        versionCode = 17
        versionName = "0.7.1"
    }

    signingConfigs {
        create("ci") {
            // CI 里由 signing-center 下发的密钥库经环境变量注入；本地不受影响
            val ksPath = System.getenv("SWITCHBOARD_KEYSTORE")
            if (!ksPath.isNullOrEmpty()) {
                storeFile = file(ksPath)
                storeType = "PKCS12"
                storePassword = System.getenv("SWITCHBOARD_STORE_PASS") ?: ""
                keyAlias = System.getenv("SWITCHBOARD_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("SWITCHBOARD_KEY_PASS") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 有 CI 密钥库时用它（跨构建稳定签名），否则退回 debug 签名兜底
            signingConfig = if (System.getenv("SWITCHBOARD_KEYSTORE") != null) {
                signingConfigs.getByName("ci")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            merges += "META-INF/xposed/*"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        // @StringRes 等注解目前只作用于构造参数；显式声明以免升级 Kotlin 后语义漂移
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
    }
}

dependencies {
    // libxposed 新 API 102：运行时由 LSPosed 提供。
    // 用本地 jar 而非 Maven AAR —— interface:102.0.0 的 AAR 元数据要求 compileSdk 37
    // （公共仓库无 android-37 平台），参照上游 libxposed 模块的做法直接对 jar 编译。
    compileOnly(files("libs/libxposed-api-102.0.0.jar"))
    // App 侧通过 XposedServiceHelper 读写 remote preferences，需要打入 APK
    implementation(libs.libxposed.service)
    // DexKit：运行期在 Gboard 进程内做特征定位
    implementation(libs.dexkit)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.activity.compose)

    testImplementation("junit:junit:4.13.2")
}
