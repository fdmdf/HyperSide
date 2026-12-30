plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val hyperSideVersionCode = providers.gradleProperty("hyperSideVersionCode").get().toInt()
val hyperSideVersionName = providers.gradleProperty("hyperSideVersionName").get()

// 发布签名：只从环境变量读取，密钥库与口令不进仓库。
// 本地没有这些变量时 release 包保持未签名（不影响 debug 构建与单测）；
// GitHub Actions 里由仓库 Secrets 注入后，assembleRelease 产出可直接安装的正式签名包。
val releaseKeystoreFile = providers.environmentVariable("HYPER_SIDE_KEYSTORE_FILE").orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { rootProject.file(it) }
    ?.takeIf { it.isFile }
val releaseKeystorePassword =
    providers.environmentVariable("HYPER_SIDE_KEYSTORE_PASSWORD").orNull?.takeIf { it.isNotEmpty() }
val releaseKeyAlias =
    providers.environmentVariable("HYPER_SIDE_KEY_ALIAS").orNull?.takeIf { it.isNotEmpty() }
val releaseKeyPassword =
    providers.environmentVariable("HYPER_SIDE_KEY_PASSWORD").orNull?.takeIf { it.isNotEmpty() }
val releaseSigningReady =
    releaseKeystoreFile != null && releaseKeystorePassword != null && releaseKeyAlias != null

android {
    namespace = "io.github.fdmdf.hyperside"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "io.github.fdmdf.hyperside"
        minSdk = 35
        targetSdk = 37
        versionCode = hyperSideVersionCode
        versionName = hyperSideVersionName

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword ?: releaseKeystorePassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            // 这是 hook 进 system_server 的模块：反射与 Xposed 入口对混淆很敏感，
            // 关掉 R8 优化，换一个"类名/成员都还在"的包，优先保证运行期可预期。
            optimization {
                enable = false
            }
            if (releaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        resources {
            merges += "META-INF/xposed/*"
        }
    }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        val suffix = if (variant.buildType == "debug") "-Debug" else ""
        variant.outputs.forEach { output ->
            output.outputFileName.set(
                output.versionName.map { version -> "HyperSide-v$version$suffix.apk" },
            )
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.runtime.compose)
    compileOnly(libs.libxposed.api)
    // framework @hide 类的编译期占位（android.view.InputChannel / InputEventReceiver）。
    // 只参与编译，绝不进 dex，否则运行时会和 bootclasspath 的真实类撞名。
    compileOnly(files(rootProject.file("libs/hidden-stubs.jar")))
    implementation(libs.dexkit)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.libxposed.service)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.ui)
    testImplementation(libs.junit)
}
