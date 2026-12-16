import org.gradle.api.GradleException
import org.gradle.api.logging.Logger
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

// 构建期校验 web/www/index.html 内联 <script> 的 JS 语法（node --check）。
// 找不到 node 时打印警告并跳过，不阻塞 Android / Desktop 构建。
fun verifyInlineScriptsWithNode(html: String, logger: Logger) {
    val scripts = Regex("""<script(?:\s[^>]*)?>([\s\S]*?)</script>""", RegexOption.IGNORE_CASE)
        .findAll(html)
        .map { it.groupValues[1] }
        .filter { it.isNotBlank() }
        .toList()
    if (scripts.isEmpty()) {
        logger.warn("[generateWebAssets] web/www/index.html 未找到内联 <script>，跳过 JS 语法校验")
        return
    }
    val tempFiles = ArrayList<File>()
    try {
        scripts.forEachIndexed { index, script ->
            val scriptFile = Files.createTempFile("airboard-inline-script-$index-", ".js").toFile()
            val logFile = Files.createTempFile("airboard-inline-check-$index-", ".log").toFile()
            tempFiles.add(scriptFile)
            tempFiles.add(logFile)
            scriptFile.writeText(script, Charsets.UTF_8)
            val process = try {
                ProcessBuilder("node", "--check", scriptFile.absolutePath)
                    .redirectErrorStream(true)
                    .redirectOutput(logFile)
                    .start()
            } catch (e: IOException) {
                logger.warn("[generateWebAssets] 未找到 node（${e.message}），跳过内联 <script> 语法校验")
                return
            }
            val finished = process.waitFor(20, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                throw GradleException("[generateWebAssets] node --check 超时（第 ${index + 1} 个内联 <script>）")
            }
            val output = logFile.readText(Charsets.UTF_8)
            if (process.exitValue() != 0) {
                throw GradleException(
                    "[generateWebAssets] web/www/index.html 第 ${index + 1} 个内联 <script> 语法校验失败：\n$output",
                )
            }
        }
    } finally {
        tempFiles.forEach { runCatching { it.delete() } }
    }
}

// 将仓库根目录的 web/www/index.html 生成为 commonMain 可用的 Kotlin 常量（WebAssets.kt），
// 这样 Android 与 Desktop 无需运行时文件系统/Assets 读取，也保证与浏览器页面唯一来源一致。
val generateWebAssets by tasks.registering {
    val webIndexFile = rootProject.layout.projectDirectory.file("web/www/index.html")
    val outputDir = layout.buildDirectory.dir("generated/webassets/kotlin")
    inputs.file(webIndexFile)
    outputs.dir(outputDir)
    doLast {
        val html = webIndexFile.asFile.readText(Charsets.UTF_8)
        require(html.contains("__AIRBOARD_FRAME_TOKEN__")) {
            "web/www/index.html 缺少 __AIRBOARD_FRAME_TOKEN__ 占位符"
        }
        require(!html.contains("\"\"\"")) { "web/www/index.html 不能包含三引号序列" }
        require(!html.endsWith("\"")) { "web/www/index.html 不能以引号结尾" }
        verifyInlineScriptsWithNode(html, logger)
        // Kotlin 原始字符串中以 ${'$'} 形式转义所有 $，避免被当作字符串模板
        val escaped = html.replace("$", "\${'$'}")
        val outFile = outputDir.get().asFile.resolve("com/hpu/airboard/server/WebAssets.kt")
        outFile.parentFile.mkdirs()
        outFile.writeText(
            buildString {
                appendLine("package com.hpu.airboard.server")
                appendLine()
                appendLine("/** 由 Gradle 任务 generateWebAssets 从 web/www/index.html 生成，请勿手改。 */")
                appendLine("internal object WebAssets {")
                appendLine("    const val FRAME_TOKEN_PLACEHOLDER: String = \"__AIRBOARD_FRAME_TOKEN__\"")
                appendLine("    val INDEX_HTML: String = \"\"\"$escaped\"\"\"")
                appendLine("}")
            },
            Charsets.UTF_8,
        )
    }
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val desktopMain by getting

        commonMain {
            kotlin.srcDir(generateWebAssets)
        }

        commonMain.dependencies {
            // Compose Multiplatform
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)

            // 协程与序列化
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)

            // Ktor Server：本地 HTTP + WebSocket（优先 CIO engine）
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.websockets)
            implementation(libs.ktor.server.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.ktor.server.call.logging)
            implementation(libs.ktor.server.status.pages)
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.kotlinx.coroutines.android)
        }

        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
        }
    }
}

android {
    namespace = "com.hpu.airboard"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.hpu.airboard"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/DEPENDENCIES"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.hpu.airboard.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "AirBoard"
            packageVersion = "1.0.0"
            description = "AirBoard 同屏批注 - 局域网屏幕共享与实时批注"
            vendor = "AirBoard"
        }
    }
}
