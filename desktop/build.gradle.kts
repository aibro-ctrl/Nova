import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

/**
 * Версия приложения — из одного места: APP_VERSION в app/build.gradle.kts (её же берёт Android).
 * CI может переопределить номер через -Pnova.desktopVersion. Раньше здесь стояло «2.13.0» по умолчанию:
 * установленная 3.6.0 считала себя 2.13.0 и предлагала обновиться до самой себя — замкнутый круг.
 */
val appVersion: String = providers.gradleProperty("nova.desktopVersion").orNull
    ?: rootProject.file("app/build.gradle.kts")
        .takeIf { it.isFile }
        ?.readText()
        ?.let { Regex("""val APP_VERSION = "([^"]+)"""").find(it)?.groupValues?.get(1) }
    ?: "0.0.0"

/** Номер версии для установщика: только цифры «X.Y.Z» (так требует MSI); «2.9.0-beta.1» → «2.9.0». */
val desktopVersion = appVersion.substringBefore('-')

/**
 * Коммит сборки: по нему видно, какая именно сборка установлена у человека.
 * Без него «версия 2.13.0» не отличить от старой копии Nova, которая осталась на компьютере.
 */
val buildCommit: String = System.getenv("GITHUB_SHA")?.take(7)?.takeIf { it.isNotBlank() }
    ?: runCatching {
        val proc = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        if (proc.waitFor() == 0) out.takeIf { it.isNotBlank() } else null
    }.getOrNull()
    ?: ""

/** Версия в ресурсы: её показывает «О программе» и по ней ищутся обновления. */
val versionResourceDir = layout.buildDirectory.dir("generated/version-resources").get().asFile
val writeVersionResource = tasks.register("writeVersionResource") {
    description = "Записывает версию приложения в ресурсы (ai/nova/desktop/version.properties)"
    val out = File(versionResourceDir, "ai/nova/desktop/version.properties")
    val supabaseOut = File(versionResourceDir, "ai/nova/desktop/supabase.properties")
    inputs.property("version", appVersion)
    inputs.property("commit", buildCommit)
    inputs.property("supabaseUrl", supabaseUrl)
    inputs.property("supabaseKey", supabaseAnonKey)
    outputs.file(out)
    outputs.file(supabaseOut)
    doLast {
        out.parentFile.mkdirs()
        // Только латиница и цифры: файл читается как ISO-8859-1.
        out.writeText("version=$appVersion\ncommit=$buildCommit\n")
        supabaseOut.writeText("url=$supabaseUrl\nkey=$supabaseAnonKey\n")
    }
}

/**
 * Адрес и публичный ключ Supabase — те же, что у Android-клиента: из переменных окружения
 * SUPABASE_URL / SUPABASE_ANON_KEY (CI), из -P или из local.properties. В репозитории их нет.
 */
val localProps: Properties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun property(name: String): String =
    (System.getenv(name) ?: providers.gradleProperty(name).orNull ?: localProps.getProperty(name) ?: "").trim()

val supabaseUrl: String = property("SUPABASE_URL").ifEmpty { property("nova.supabaseUrl") }
val supabaseAnonKey: String = property("SUPABASE_ANON_KEY").ifEmpty { property("nova.supabaseKey") }

sourceSets.named("main") { resources.srcDir(files(versionResourceDir).builtBy(writeVersionResource)) }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    // Общие Compose-компоненты с телефоном: графики и органический фон.
    sourceSets.named("main") { kotlin.srcDir("../shared-ui/src/main/kotlin") }
}

/**
 * Система, для которой собирается установщик: набор нативных библиотек нужен ровно один — под неё.
 * jpackage не умеет собирать пакет для чужой системы, поэтому же признаку выбирается формат установщика.
 */
val hostOs: String = System.getProperty("os.name").orEmpty()
val hostArch: String = System.getProperty("os.arch").orEmpty()
val hostPlatform: String = when {
    hostOs.startsWith("Windows") -> if (hostArch.contains("aarch64")) "win-arm64" else "win-x64"
    hostOs.startsWith("Mac") -> if (hostArch.contains("aarch64")) "osx-aarch64" else "osx-x64"
    else -> if (hostArch.contains("aarch64")) "linux-aarch64" else "linux-x64"
}

// Встроенный «Голос Нова»: офлайн-синтез sherpa-onnx (Apache-2.0) — тот же движок и те же голоса, что на телефоне.
// Java API и нативная библиотека под систему сборки берутся из официального релиза sherpa-onnx один раз
// и лежат в desktop/libs: без своей нативной библиотеки голос в установщике молчит.
val sherpaVersion = "1.13.8"
// Контрольные суммы закреплены: подменённый или повреждённый файл сборка не примет.
val sherpaNativeChecksums = mapOf(
    "win-x64" to "33fbdbd5410e9ba9bdda94aa164ec8f7825bb49246420d8ce9bdd88219d97039",
    "win-arm64" to "986660bef51f0ca4f5635b763c172c64bb056eabebcd319f42185d7b23337fb8",
    "linux-x64" to "30c93b59381113f9c20aedbbf9fc1ad399158f6bc03dddc0f8934a6e28e069ba",
    "linux-aarch64" to "5123d2e48ae1a7ce82ba89ce153906c651bf418a63db2f7dff82265e6d49c104",
    "osx-aarch64" to "42e272180c8836127f024f3335d7afcdfb30fe0164b78330d5d449034e34ce34",
    "osx-x64" to "9190c28951d85efdbd376bae6b6dff12993311ad605945289e8459bf9c886a96",
)
val sherpaChecksums = linkedMapOf(
    "sherpa-onnx-jvm-$sherpaVersion.jar" to "77b7b047fade4eadada96b568eb92615049aaf1dc317c7244e46c1ea38b9a63b",
    "sherpa-onnx-native-lib-$hostPlatform-$sherpaVersion.jar" to sherpaNativeChecksums.getValue(hostPlatform),
)
val sherpaJars = sherpaChecksums.keys.toList()
val sherpaDir: File = file("libs")
sherpaJars.forEach { name ->
    val jar = File(sherpaDir, name)
    if (!jar.exists()) {
        sherpaDir.mkdirs()
        val tmp = File(jar.path + ".part")
        logger.lifecycle("Скачиваю $name…")
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/$name"
        val viaJava = runCatching {
            URI(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
        }.isSuccess
        // За прокси Java может не доверять сертификату сайта: тогда тот же файл качает системный curl.
        if (!viaJava) {
            logger.lifecycle("Java не смогла скачать $name — пробую curl")
            val code = ProcessBuilder("curl", "-fsSL", "--retry", "3", "-o", tmp.path, url).inheritIO().start().waitFor()
            if (code != 0) throw GradleException("$name: скачать не удалось (curl вернул $code)")
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(tmp.readBytes()).joinToString("") { "%02x".format(it) }
        if (digest != sherpaChecksums.getValue(name)) {
            tmp.delete()
            throw GradleException("$name: неверная контрольная сумма $digest")
        }
        tmp.renameTo(jar)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(files(sherpaJars.map { File(sherpaDir, it) }))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.sqldelight.sqlite.driver)
    implementation(libs.ktor.client.java)
    implementation(libs.kotlinx.coroutines.swing)
    // Распознавание речи без интернета (те же модели Vosk, что на телефоне) и шифрование ключей средствами Windows (DPAPI).
    implementation(libs.vosk.desktop)
    implementation(libs.jna)
    implementation(libs.jna.platform)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

/**
 * Скриншоты для README: окно клиента рисуется офскрин (см. DocsScreenshots.kt), без окна и без
 * разрешения «Запись экрана». Данные — во временной папке, чтобы в документацию не попали личные записи.
 */
tasks.register<JavaExec>("screenshots") {
    group = "documentation"
    description = "Рисует скриншоты клиента для компьютера в docs/screenshots"
    mainClass = "ai.nova.desktop.DocsScreenshotsKt"
    classpath = sourceSets["main"].runtimeClasspath
    systemProperty("java.awt.headless", "true")
    workingDir = rootProject.projectDir
    // Русский текст в интерфейсе и в подписях путей — читаем файлы и выводим как UTF-8.
    jvmArgs("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8")
}

tasks.test {
    testLogging {
        events("failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

/**
 * MSI с русским мастером установки (Windows).
 *
 * Штатная :desktop:packageMsi собирает окна по-английски: Gradle-плагин Compose передаёт jpackage
 * собственный --resource-dir и очищает его, поэтому переводы из desktop/packaging/windows туда не попадают.
 * Здесь MSI собирается отдельным вызовом jpackage поверх готового образа приложения.
 */
tasks.register<Exec>("packageMsiRu") {
    group = "compose desktop"
    description = "Собирает MSI с русским установщиком (только Windows)"
    dependsOn("createDistributable")
    onlyIf { System.getProperty("os.name").orEmpty().startsWith("Windows") }
    workingDir = rootProject.projectDir
    commandLine(
        "powershell.exe", "-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
        "-File", "scripts/package-windows-msi.ps1", "-Version", desktopVersion,
    )
}

compose.desktop {
    application {
        mainClass = "ai.nova.desktop.MainKt"
        nativeDistributions {
            // Формат установщика зависит от системы: на Windows — MSI и EXE, на macOS — DMG,
            // на Linux — deb и rpm. jpackage не умеет собирать чужой формат, поэтому список по хосту.
            targetFormats(
                *when {
                    hostOs.startsWith("Windows") -> arrayOf(TargetFormat.Msi, TargetFormat.Exe)
                    hostOs.startsWith("Mac") -> arrayOf(TargetFormat.Dmg)
                    else -> arrayOf(TargetFormat.Deb, TargetFormat.Rpm)
                },
            )
            packageName = "Nova"
            packageVersion = desktopVersion
            // Метаданные установщика — латиницей: WiX без настройки кодовой страницы не принимает кириллицу.
            description = "Nova personal assistant"
            // Издатель в установщике и «Программах и компонентах».
            vendor = "aibro"
            // Кириллица в командах и ответах: JNA (Vosk) и файлы читаются как UTF-8, а не как ANSI-кодовая страница.
            jvmArgs += listOf(
                "-Dfile.encoding=UTF-8",
                "-Djna.encoding=UTF-8",
                "-Dsun.stdout.encoding=UTF-8",
                "-Dsun.stderr.encoding=UTF-8",
                // Память JVM: без потолка она равна 1/4 ОЗУ (на 16 ГБ — до 4 ГБ резерва) и после
                // всплеска долго держит занятые страницы. Приложению хватает 768 МБ: данные маленькие,
                // тяжёлые модели (речь, LLM) живут в своих процессах, а не в куче Java.
                "-Xms64m",
                "-Xmx768m",
                "-XX:MaxMetaspaceSize=192m",
                // G1 по умолчанию разрешает оставлять до 70% кучи свободной и не отдаёт её ОС.
                // Возвращаем память системе, когда нагрузка спала, — «Диспетчер задач» это увидит.
                "-XX:+UseG1GC",
                "-XX:MaxHeapFreeRatio=20",
                "-XX:MinHeapFreeRatio=10",
            )
            // java.sql — SQLite, jdk.crypto.ec — HTTPS к AI, java.desktop — микрофон и трей, jdk.unsupported — JNA (Vosk, DPAPI),
            // jdk.httpserver — приём здоровья с телефона по домашней сети (без него приём молча не поднимается),
            // java.management — загрузка процессора в плашке «нагрузка» на главном экране (без неё окно падало при запуске).
            modules("java.sql", "jdk.crypto.ec", "java.net.http", "java.desktop", "jdk.unsupported", "java.naming", "jdk.httpserver", "java.management")
            // Модель речи и голос кладутся в resources/common в CI (scripts/prepare-desktop-resources.*)
            // и попадают в установщик: Compose сам берёт от корня resources общую папку common.
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            macOS {
                // Значок приложения в Dock и в образе установщика — тот же знак, что на телефоне.
                val icns = project.file("src/main/resources/icons/nova.icns")
                if (icns.exists()) iconFile.set(icns)
                bundleID = "ai.nova.desktop"
            }
            linux {
                // Имя пакета в deb и rpm — строчными: так требуют менеджеры пакетов.
                packageName = "nova"
                // Сопровождающий и тип лицензии: без них apt и dnf показывают пустые поля.
                // jpackage сам добавляет издателя, поэтому здесь только адрес: «aibro <aibrogame@gmail.com>».
                debMaintainer = "aibrogame@gmail.com"
                rpmLicenseType = "Proprietary"
                appCategory = "Utility"
                menuGroup = "Utility"
                // Ярлык в меню приложений — чтобы Нова запускалась как обычная программа, а не из консоли.
                shortcut = true
                iconFile.set(project.file("src/main/resources/icons/nova.png"))
            }
            windows {
                // Значок программы, ярлыка и «Установка и удаление программ» — тот же, что на телефоне.
                iconFile.set(project.file("src/main/resources/icons/nova.ico"))
                menu = true
                menuGroup = "Nova"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                // Постоянный идентификатор: новая версия ставится поверх старой, а не рядом.
                upgradeUuid = "6f1c2b8e-4c1a-4f5e-9d2b-7a3e0c5d8b41"
            }
        }
    }
}

/**
 * Портативный ZIP для тестов: папка приложения целиком, без установщика.
 *
 * Нужен, чтобы дать «просто запустить» тому, кто не хочет ставить MSI: распаковал и запустил.
 * jpackage собирает образ только под текущую систему, поэтому имя файла содержит платформу сборки.
 */
tasks.register<Zip>("portableZip") {
    group = "compose desktop"
    description = "ZIP с приложением под текущую систему (для тестов без установщика)"
    dependsOn("createDistributable")
    from(layout.buildDirectory.dir("compose/binaries/main/app"))
    archiveFileName.set("Nova-$desktopVersion-portable-$hostPlatform.zip")
    destinationDirectory.set(rootProject.layout.projectDirectory.dir("dist"))
}
