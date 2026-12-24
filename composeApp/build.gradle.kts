import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.logging.Logger
import org.gradle.api.tasks.bundling.Zip
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

// Windows 默认关闭 Compose 的 WiX 自动下载（离线/无法访问 GitHub 时会在配置期失败），
// 由 verifyPackagingPrerequisites 统一提示 WIX_PATH/离线 zip；如网络可访问 GitHub 可传 -Pairboard.allowWixDownload=true。
if (!project.hasProperty("airboard.allowWixDownload") &&
    !extra.has("compose.desktop.application.downloadWix")
) {
    extra.set("compose.desktop.application.downloadWix", "false")
}

// ===== 版本单一来源 =====
// AppConfig.APP_VERSION 是唯一版本来源；构建期读取并校验 jpackage 格式，避免打包版本与 Android 版本双写。
val appVersion: String = run {
    val appConfigFile = layout.projectDirectory
        .file("src/commonMain/kotlin/com/hpu/airboard/core/AppConfig.kt").asFile
    val text = appConfigFile.readText(Charsets.UTF_8)
    val raw = Regex("const val APP_VERSION\\s*:\\s*String\\s*=\\s*\"([^\"]+)\"")
        .find(text)?.groupValues?.get(1)
        ?: throw GradleException("无法从 AppConfig.kt 读取 APP_VERSION")
    if (!Regex("^\\d+\\.\\d+\\.\\d+$").matches(raw)) {
        throw GradleException("APP_VERSION 必须为 MAJOR.MINOR.PATCH 纯数字格式（jpackage 要求），当前：$raw")
    }
    raw
}

// ===== 桌面打包图标生成（JDK 自带 BufferedImage + Graphics2D + ImageIO，不引入新依赖） =====

/**
 * 打包图标绘制：复刻 desktopMain `DesktopAirBoardIcon.draw()` 与 Android
 * `res/drawable/ic_launcher_foreground.xml` 的同一套几何（108×108 viewport）：
 * 深色 #0E1014 底 + 白色显示器轮廓/底座 + 橙色 #FF6B35 折线笔迹。
 * 构建脚本无法直接调用 app 源码，改动时须同步 `DesktopAirBoardIcon.kt`。
 */
fun drawAirBoardIcon(size: Int): BufferedImage {
    val imageSize = size.coerceAtLeast(16)
    val image = BufferedImage(imageSize, imageSize, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)

        val s = imageSize.toFloat()
        val k = s / 108f
        val compact = s <= 32f
        val stroke = if (s <= 64f) maxOf(4f * k, s * 0.042f) else 4f * k

        val corner = (s * 0.16f).toInt().coerceAtLeast(1)
        g.color = Color(0x0E, 0x10, 0x14, 255)
        g.fillRoundRect(0, 0, imageSize, imageSize, corner, corner)

        g.stroke = BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = Color(0xF5, 0xF7, 0xFA, 255)
        g.draw(RoundRectangle2D.Float(30f * k, 34f * k, 48f * k, 38f * k, 16f * k, 16f * k))

        if (compact) {
            g.draw(Line2D.Float(44f * k, 79f * k, 64f * k, 79f * k))
        } else {
            g.draw(Line2D.Float(54f * k, 72f * k, 54f * k, 79f * k))
            g.draw(Line2D.Float(44f * k, 81f * k, 64f * k, 81f * k))
        }

        g.color = Color(0xFF, 0x6B, 0x35, 255)
        g.stroke = BasicStroke(
            if (compact) stroke * 0.95f else stroke,
            BasicStroke.CAP_ROUND,
            BasicStroke.JOIN_ROUND,
        )
        val trace = Path2D.Float()
        trace.moveTo(41f * k, 58f * k)
        if (compact) {
            // ≤32px 简化为两段折峰，避免三段细节在 8px 内糊成色块
            trace.lineTo(54f * k, 46f * k)
            trace.lineTo(67f * k, 55f * k)
        } else {
            trace.lineTo(50f * k, 47f * k)
            trace.lineTo(56f * k, 54f * k)
            trace.lineTo(67f * k, 43f * k)
        }
        g.draw(trace)
    } finally {
        g.dispose()
    }
    return image
}

/** 生成标准 Windows ICO：16/32/48 为 32 位 BGRA DIB，256 使用 PNG 压缩载荷（Vista+ 标准）。 */
fun writeIcoIcon(output: File, sizes: List<Int>) {
    val entries = sizes.map { size ->
        val image = drawAirBoardIcon(size)
        val w = image.width
        val h = image.height
        val data = ByteArrayOutputStream()
        if (size >= 256) {
            ImageIO.write(image, "png", data)
        } else {
            val maskRowBytes = ((w + 31) / 32) * 4
            fun le16(v: Int) {
                data.write(v and 0xFF)
                data.write((v ushr 8) and 0xFF)
            }
            fun le32(v: Int) {
                data.write(v and 0xFF)
                data.write((v ushr 8) and 0xFF)
                data.write((v ushr 16) and 0xFF)
                data.write((v ushr 24) and 0xFF)
            }
            // BITMAPINFOHEADER：biHeight = 2 * height（XOR + AND）
            le32(40)
            le32(w)
            le32(h * 2)
            le16(1)
            le16(32)
            le32(0)
            le32(0)
            le32(0)
            le32(0)
            le32(0)
            le32(0)
            for (y in h - 1 downTo 0) {
                for (x in 0 until w) {
                    val argb = image.getRGB(x, y)
                    data.write(argb and 0xFF)
                    data.write((argb ushr 8) and 0xFF)
                    data.write((argb ushr 16) and 0xFF)
                    data.write((argb ushr 24) and 0xFF)
                }
            }
            data.write(ByteArray(maskRowBytes * h))
        }
        Pair(size, data.toByteArray())
    }

    val out = ByteArrayOutputStream()
    fun le16(v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
    fun le32(v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }
    // ICONDIR
    le16(0)
    le16(1)
    le16(entries.size)
    var offset = 6 + 16 * entries.size
    entries.forEach { (size, bytes) ->
        out.write(if (size >= 256) 0 else size)
        out.write(if (size >= 256) 0 else size)
        out.write(0)
        out.write(0)
        le16(1)
        le16(32)
        le32(bytes.size)
        le32(offset)
        offset += bytes.size
    }
    entries.forEach { (_, bytes) -> out.write(bytes) }
    output.parentFile?.mkdirs()
    output.writeBytes(out.toByteArray())
}

/** 生成标准 macOS ICNS：使用 PNG 载荷块（icp4/icp5/ic07/ic08/ic09）。 */
fun writeIcnsIcon(output: File, entries: List<Pair<String, Int>>) {
    val chunks = entries.map { (type, size) ->
        val png = ByteArrayOutputStream().use { out ->
            ImageIO.write(drawAirBoardIcon(size), "png", out)
            out.toByteArray()
        }
        val length = png.size + 8
        val header = byteArrayOf(
            type[0].code.toByte(),
            type[1].code.toByte(),
            type[2].code.toByte(),
            type[3].code.toByte(),
            (length ushr 24).toByte(),
            (length ushr 16).toByte(),
            (length ushr 8).toByte(),
            length.toByte(),
        )
        header + png
    }
    val total = 8 + chunks.sumOf { it.size }
    val fileHeader = byteArrayOf(
        'i'.code.toByte(),
        'c'.code.toByte(),
        'n'.code.toByte(),
        's'.code.toByte(),
        (total ushr 24).toByte(),
        (total ushr 16).toByte(),
        (total ushr 8).toByte(),
        total.toByte(),
    )
    output.parentFile?.mkdirs()
    output.writeBytes(fileHeader + chunks.reduce { acc, bytes -> acc + bytes })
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

// 生成桌面打包图标到 build/generated/packaging/icons（PNG/ICO/ICNS），供 nativeDistributions 各平台引用。
val packagingIconsDir = layout.buildDirectory.dir("generated/packaging/icons")
val generatePackagingIcons by tasks.registering {
    group = "compose desktop"
    description = "生成桌面打包图标（PNG / ICO / ICNS，使用 JDK 自带 BufferedImage + ImageIO）"
    outputs.dir(packagingIconsDir)
    doLast {
        val dir = packagingIconsDir.get().asFile
        dir.mkdirs()
        ImageIO.write(drawAirBoardIcon(512), "png", File(dir, "airboard.png"))
        writeIcoIcon(File(dir, "airboard.ico"), listOf(16, 32, 48, 256))
        writeIcnsIcon(
            File(dir, "airboard.icns"),
            listOf("icp4" to 16, "icp5" to 32, "ic07" to 128, "ic08" to 256, "ic09" to 512),
        )
        // Compose 1.7.3 在 Windows 上对 app-image 也会读取 wixToolsetDir（仅用于拼 PATH），
        // 而 app-image 实际不需要 WiX；这里准备一个空目录供其引用，避免误触发 WiX 下载。
        layout.buildDirectory.dir("compose/tmp/empty-wix").get().asFile.mkdirs()
        logger.lifecycle("[generatePackagingIcons] 已生成桌面打包图标：${dir.absolutePath}")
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
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.zxing.core)
        }

        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.zxing.core)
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
        // 与桌面打包版本统一来源于 AppConfig.APP_VERSION
        versionName = appVersion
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
            // 与 AppConfig.APP_VERSION 单一来源对齐（原为硬编码 1.0.0）
            packageVersion = appVersion
            description = "AirBoard 同屏批注 - 局域网屏幕共享与实时批注"
            vendor = "AirBoard"
            copyright = "Copyright (c) 2026 AirBoard"
            // Compose 默认模块（java.base / java.desktop / java.logging / jdk.crypto.ec）之外，按
            // suggestRuntimeModules 结果补充 java.instrument / java.management / jdk.unsupported，
            // 并补充 Ktor CIO 网络解析可能用到的 java.naming
            modules("java.instrument", "java.management", "jdk.unsupported", "java.naming")
            windows {
                iconFile.set(layout.buildDirectory.file("generated/packaging/icons/airboard.ico"))
                upgradeUuid = "6f3b0a52-2c1e-4b7a-9f0d-8a4e6c2b1d90"
                shortcut = true
                menuGroup = "AirBoard"
            }
            macOS {
                iconFile.set(layout.buildDirectory.file("generated/packaging/icons/airboard.icns"))
                bundleID = "com.hpu.airboard"
                packageName = "AirBoard"
                packageVersion = appVersion
                packageBuildVersion = appVersion
                appCategory = "public.app-category.productivity"
            }
            linux {
                iconFile.set(layout.buildDirectory.file("generated/packaging/icons/airboard.png"))
                // 包标识与 Android applicationId / macOS bundleID 保持一致
                packageName = "com.hpu.airboard"
                debMaintainer = "AirBoard <airboard@localhost>"
                appCategory = "Utility"
                shortcut = true
            }
        }
    }
}

// ===== 桌面打包辅助任务与前置检查 =====

fun currentOsTag(): String {
    val name = System.getProperty("os.name").orEmpty().lowercase()
    return when {
        name.contains("win") -> "windows"
        name.contains("mac") || name.contains("darwin") -> "macos"
        name.contains("linux") -> "linux"
        else -> "other"
    }
}

fun currentArchTag(): String {
    val arch = System.getProperty("os.arch").orEmpty().lowercase()
    return when (arch) {
        "amd64", "x86_64" -> "x64"
        "aarch64", "arm64" -> "arm64"
        "x86", "i386", "i686" -> "x86"
        else -> arch.ifBlank { "unknown" }
    }
}

fun verifyPackagingPrerequisites(project: Project, task: Task) {
    val javaHome = File(System.getProperty("java.home"))
    val jpackageName = if (currentOsTag() == "windows") "jpackage.exe" else "jpackage"
    val jpackage = File(javaHome, "bin/$jpackageName")
    if (!jpackage.isFile) {
        throw GradleException(
            "未找到 jpackage（${jpackage.absolutePath}）。桌面打包需要 JDK 21（已内置 jpackage），" +
                "请将 JAVA_HOME 指向 JDK 21 后重试 :composeApp:${task.name}",
        )
    }
    val major = JavaVersion.current().majorVersion.toIntOrNull() ?: 0
    if (major < 21) {
        throw GradleException(
            "当前构建 JDK 为 $major，桌面打包需要 JDK 21（jpackage 已内置）。" +
                "请将 JAVA_HOME 指向 JDK 21（例如 \"C:\\Program Files\\Java\\jdk-21.0.6\"）后重试 :composeApp:${task.name}",
        )
    }
    if (currentOsTag() == "windows" && (task.name == "packageMsi" || task.name == "packageExe")) {
        val wixPath = System.getenv("WIX_PATH")
        val cachedWixZip = project.gradle.gradleUserHomeDir.resolve("compose-jb/wix311.zip")
        val unzippedWix = project.rootProject.layout.buildDirectory.dir("wix311").get().asFile
        val hasWix = (!wixPath.isNullOrBlank() && File(wixPath).isDirectory) ||
            cachedWixZip.isFile || File(unzippedWix, "light.exe").isFile
        val allowDownload = project.findProperty("airboard.allowWixDownload") == "true"
        if (!hasWix && !allowDownload) {
            throw GradleException(
                "Windows 安装包（Msi/Exe）需要 WiX Toolset 3.x：请安装 WiX 并设置环境变量 WIX_PATH，" +
                    "或离线放置 wix311-binaries.zip 到 $cachedWixZip；" +
                    "如网络可访问 GitHub，可追加 -Pairboard.allowWixDownload=true 让 Compose 自动下载；" +
                    "免安装可执行目录请改用 :composeApp:packagePortable。",
            )
        }
    }
}

// 所有 jpackage 相关任务先确保图标已生成，并在执行前校验 JDK/jpackage（及 Windows 的 WiX）前置条件。
val jpackageTaskNames = setOf(
    "createDistributable",
    "runDistributable",
    "packageMsi",
    "packageExe",
    "packageDmg",
    "packagePkg",
    "packageDeb",
    "packageRpm",
)
tasks.configureEach {
    if (name in jpackageTaskNames) {
        dependsOn(generatePackagingIcons)
        doFirst {
            verifyPackagingPrerequisites(project, this)
        }
    } else if (name == "run") {
        // 开发运行只依赖图标生成，不强制 JDK 21（打包任务才要求）
        dependsOn(generatePackagingIcons)
    }
}

// Compose 1.7.3 在 Windows 上对 app-image 任务也会强制读取 wixToolsetDir（只用于 PATH 前置）；
// app-image 不依赖 WiX，指向 build 下的空目录即可，不伪造 MSI/EXE 安装包能力。
tasks.withType<AbstractJPackageTask>().configureEach {
    if (targetFormat == TargetFormat.AppImage) {
        wixToolsetDir.set(layout.buildDirectory.dir("compose/tmp/empty-wix"))
    }
}

// 统一入口：按当前 OS 自动选择 nativeDistributions 的安装包格式（Windows: Msi / macOS: Dmg / Linux: Deb）。
val packageDistribution by tasks.registering {
    group = "compose desktop"
    description = "按当前操作系统构建本地安装包（Windows: Msi / macOS: Dmg / Linux: Deb），其他平台跳过并提示"
    val osTag = currentOsTag()
    when (osTag) {
        "windows" -> dependsOn("packageMsi")
        "macos" -> dependsOn("packageDmg")
        "linux" -> dependsOn("packageDeb")
    }
    doLast {
        val formatDir = when (osTag) {
            "windows" -> "msi"
            "macos" -> "dmg"
            "linux" -> "deb"
            else -> null
        }
        if (formatDir == null) {
            throw GradleException(
                "当前操作系统（${System.getProperty("os.name")}）不在 nativeDistributions 支持范围（Windows/macOS/Linux）内，已跳过打包",
            )
        }
        val outputDir = layout.buildDirectory.dir("compose/binaries/main/$formatDir").get().asFile
        logger.lifecycle("[packageDistribution] 打包完成，产物目录：${outputDir.absolutePath}")
        outputDir.listFiles()?.forEach { file ->
            logger.lifecycle("  - ${file.name}（${file.length()} 字节）")
        }
    }
}

// 免安装便携包：基于 jpackage app-image（createDistributable）压缩为 zip，不依赖 WiX。
// 输出：composeApp/build/compose/binaries/main/portable/AirBoard-<version>-<os>-<arch>.zip
val packagePortable by tasks.registering(Zip::class) {
    group = "compose desktop"
    description = "生成免安装便携包（jpackage app-image 压缩为 zip，不依赖 WiX）"
    dependsOn("createDistributable")
    archiveBaseName.set("AirBoard")
    archiveVersion.set(appVersion)
    archiveClassifier.set("${currentOsTag()}-${currentArchTag()}")
    destinationDirectory.set(layout.buildDirectory.dir("compose/binaries/main/portable"))
    from(layout.buildDirectory.dir("compose/binaries/main/app/AirBoard")) {
        into("AirBoard")
    }
    doLast {
        val zipFile = archiveFile.get().asFile
        logger.lifecycle("[packagePortable] 便携包已生成：${zipFile.absolutePath}（${zipFile.length()} 字节）")
    }
}
