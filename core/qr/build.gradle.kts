import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// :core-qr — QR-коды: рисуем код связки и разбираем кадр камеры одинаково на телефоне,
// часах и компьютере. Один внешний инструмент (zxing) и никаких других зависимостей.
plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.zxing.core)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}
