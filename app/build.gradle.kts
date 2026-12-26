plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    // 对话/任务数据用 kotlinx.serialization(依赖已经在 libs 里,core 也在用)
    alias(libs.plugins.kotlin.serialization)
}

// 关于页上的构建编号:当前提交的短哈希;没有 git(如从源码包编译)时写 dev
val gitHash: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: "dev"

android {
    namespace = "com.wangzan101.mika"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.wangzan101.mika"
        minSdk = 29
        targetSdk = 35
        versionCode = 71
        versionName = "0.1.70"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        // 关于页版本号后的 Beta 标记;出正式版时改成 false
        buildConfigField("boolean", "BETA", "true")
        buildConfigField("boolean", "ADB_LOGS", "false")
    }

    // 保留的原生库(ML Kit / SQLCipher)不再需要从 nativeLibraryDir 直接执行,按 AGP 默认方式打包:
    // .so 不压缩、由 AGP 8.5.1+ 按 16 KB 页对齐写入 APK;16 KB 由 CI 的 zipalign -P 16 与 check_16kb.py 共同把关。

    // 发布用的包(perf、release)按架构再出一份:除了全架构包,另出只带 arm64-v8a 原生库的小包。
    // 两个包代码、资源、版本号、签名都一样,只差 lib/ 下的其他架构;各自是完整 APK,不是一起安装的拆分包。
    // 产物:app-universal-<类型>.apk、app-arm64-v8a-<类型>.apk。拆分对所有构建类型生效,
    // 所以只在这次构建要出 perf/release 包时打开,单独构建调试包时产物仍是 app-debug.apk。
    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { Regex("(?i)(perf|release)").containsMatchIn(it) }
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }
    androidResources {
        ignoreAssetsPatterns += listOf(
            "!.svn", "!.git", "!.ds_store", "!*.scc", ".*", "<dir>_*", "!CVS", "!thumbs.db", "!picasa.ini", "!*~",
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        // 真机验收时并排安装,保留发行版和用户数据;默认构建标识不变。
        if (providers.gradleProperty("devInstall").isPresent) getByName("debug") {
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "Mika Dev")
        }
        // 看流畅度用的包:和发布版一样不可调试(调试包不做预先编译,界面慢好几倍,手感不作数),
        // 用本机调试签名,能直接覆盖调试包、保留数据;可被性能工具采样。./gradlew :app:assemblePerf
        create("perf") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
            // 真机比较滑动手感也用优化包,仍覆盖 .dev 测试版并保留它的数据。
            if (providers.gradleProperty("devInstall").isPresent) {
                applicationIdSuffix = ".dev"
                resValue("string", "app_name", "Mika Dev")
            }
        }
        // 本地日志检查包：并排安装，允许 adb run-as，首次启动即记录详细 Trace。
        create("logs") {
            initWith(getByName("perf"))
            applicationIdSuffix = ".logs"
            versionNameSuffix = "-logs"
            isDebuggable = true
            isProfileable = false
            resValue("string", "app_name", "Mika Logs")
            buildConfigField("boolean", "ADB_LOGS", "true")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    // 存量问题冻结在 lint-baseline.xml,CI 只拦新增;重新生成:./gradlew :app:updateLintBaseline
    lint {
        baseline = file("lint-baseline.xml")
        lintConfig = file("lint.xml")
        // CI 的失败诊断读 XML 报告,显式打开避免版本默认值变化
        xmlReport = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    constraints {
        // Tink/DataStore 传递依赖的 protobuf-javalite 统一到现有 4.36.2(不额外引入别的 protobuf 运行时)
        implementation("com.google.protobuf:protobuf-javalite:${libs.versions.protobuf.get()}")
    }
    implementation(libs.protobuf.lite)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.window)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    // 隐私对话(P4):Tink 信封加密、datastore-tink 加密锁状态、SQLCipher 加密数据库;不引入 EncryptedSharedPreferences 旧库、旧 SQLCipher、tink-java
    implementation(libs.tink.android)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.datastore.tink)
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.commonmark)
    implementation(libs.haze)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    // 识别模型随 APK 安装；首次使用不依赖 Play 服务下载(中/英,ColorOS/OriginOS 视觉兜底的本地 OCR)。
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    // 沙箱路径契约(core 的 testFixtures):AndroidSandbox 在 JVM 与真机上都跑同一套
    testImplementation(testFixtures(project(":core")))
    androidTestImplementation(testFixtures(project(":core")))

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // Compose BOM 的旧传递版本在 Android 17 上调用已移除的 InputManager.getInstance。
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
}

// JVM 单测只在 debug 上跑:release/perf/logs 的代码与 debug 相同,各编一遍、跑一遍只是重复(裸 :app:test 还会因此内存不够)
androidComponents {
    beforeVariants { variant -> if (variant.buildType != "debug") variant.enableUnitTest = false }
}

// 发布包签名:assembleRelease 出包后接着用发布密钥签,并带上从旧证书(早期版本用的本机调试证书)换到发布密钥的
// 证明 signing/mika.lineage,装着旧版的手机能直接覆盖升级。密钥和密码只放在本机 ~/.gradle/gradle.properties
// (mikaReleaseStoreFile / mikaReleaseStorePassword / mikaReleaseKeyAlias / mikaOldStoreFile),缺了就跳过,
// 产物仍只是 *-unsigned.apk。签好的包:outputs/apk/release/Mika-v<版本>.apk、Mika-v<版本>-arm64.apk。说明见 docs/dev/release.md
val releaseSigning: Map<String, String?> =
    listOf("mikaReleaseStoreFile", "mikaReleaseStorePassword", "mikaReleaseKeyAlias", "mikaOldStoreFile")
        .associateWith { providers.gradleProperty(it).orNull }
val signReleaseApks by tasks.registering {
    description = "Signs the release APKs with the release key and the rotation lineage from the old certificate."
    onlyIf { releaseSigning.values.all { it != null } }
    val version = android.defaultConfig.versionName
    val dir = layout.buildDirectory.dir("outputs/apk/release")
    val lineage = file("signing/mika.lineage")
    val apksigner = android.sdkDirectory.resolve("build-tools/${android.buildToolsVersion}/apksigner")
    doLast {
        val out = dir.get().asFile
        mapOf("universal" to "Mika-v$version.apk", "arm64-v8a" to "Mika-v$version-arm64.apk").forEach { (abi, name) ->
            val signed = out.resolve(name)
            val process = ProcessBuilder(
                apksigner.path, "sign",
                // 第一个签名者是旧证书:v1/v2 签名和换钥证明都要它
                "--ks", releaseSigning.getValue("mikaOldStoreFile"), "--ks-pass", "pass:android",
                "--ks-key-alias", "androiddebugkey", "--key-pass", "pass:android",
                "--next-signer", "--ks", releaseSigning.getValue("mikaReleaseStoreFile"),
                "--ks-pass", "env:MIKA_RELEASE_STORE_PASSWORD", "--ks-key-alias", releaseSigning.getValue("mikaReleaseKeyAlias"),
                "--lineage", lineage.path,
                // 默认只在 Android 13+ 换用新密钥;minSdk 29 的手机都认 v3 换钥,统一从 Android 9 起用新密钥
                "--rotation-min-sdk-version", "28",
                "--out", signed.path, out.resolve("app-$abi-release-unsigned.apk").path,
            ).inheritIO()
            process.environment()["MIKA_RELEASE_STORE_PASSWORD"] = releaseSigning.getValue("mikaReleaseStorePassword")
            check(process.start().waitFor() == 0) { "apksigner failed for $name" }
            out.resolve("$name.idsig").delete()
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(signReleaseApks) }

// LicensesTest 读仓库的 licenses/THIRD_PARTY_NOTICES.md:让它参与测试的增量判断
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("licenses/THIRD_PARTY_NOTICES.md")).withPropertyName("thirdPartyNotices")
}
