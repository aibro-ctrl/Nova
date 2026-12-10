pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Tesseract4Android (офлайн-OCR) публикуется на JitPack.
        maven("https://jitpack.io")
    }
}

rootProject.name = "nova"

// :core — платформенно-независимое ядро (Kotlin/JVM): домен, AI, память, синхронизация.
include(":core")

// Ядро разрезано: записи домена и QR — отдельные модули без зависимостей.
// Они подключаются к :core через api, поэтому клиентам по-прежнему достаточно одной зависимости.
include(":core-model")
project(":core-model").projectDir = file("core/model")
include(":core-qr")
project(":core-qr").projectDir = file("core/qr")

// :desktop — клиент для Windows (Compose Desktop) на том же ядре. Отключается свойством nova.skipDesktop=true.
if (providers.gradleProperty("nova.skipDesktop").orNull != "true") {
    include(":desktop")
}

// :app и :wear — Android-клиенты. Свойство nova.skipAndroid=true отключает оба:
// без Android Gradle Plugin эти модули не собираются, а собирать их на сервере без SDK незачем.
val skipAndroid = providers.gradleProperty("nova.skipAndroid").orNull == "true"

// :wear — приложение для часов (Wear OS). Собирается отдельным APK и ставится на часы.
if (!skipAndroid && providers.gradleProperty("nova.skipWear").orNull != "true") {
    include(":wear")
}

if (!skipAndroid) {
    include(":app")
}
