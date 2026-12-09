import java.io.File

plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/**
 * Нова на часах (Wear OS 3 и новее, Galaxy Watch 4–9).
 *
 * Задача приложения — быть датчиком рядом с телефоном: шаги и пульс читаются на часах
 * и уходят телефону напрямую через Wear OS Data Layer, без интернета и без сторонних
 * приложений здоровья. Всё остальное (ответы, разговор) делает Нова на телефоне.
 */
/**
 * Ключ подписи — тот же, что у телефона: релизный APK часов должен ставиться поверх прошлого.
 * Без ключа (обычная локальная сборка) берётся debug-подпись, а в релизном workflow
 * с -Pnova.requireSigning=true сборка без настоящего ключа падает, а не публикует debug-APK.
 */
fun config(name: String): String =
    (System.getenv(name) ?: providers.gradleProperty(name).orNull ?: "").trim()

val releaseKeystoreFile = config("NOVA_KEYSTORE_FILE")
val hasReleaseSigning = releaseKeystoreFile.isNotEmpty() && File(releaseKeystoreFile).exists()
val requireReleaseSigning = project.findProperty("nova.requireSigning") == "true"

android {
    namespace = "ai.nova.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "ai.nova.wear"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = System.getenv("NOVA_VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "3.11.0"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = File(releaseKeystoreFile)
                storePassword = config("NOVA_KEYSTORE_PASSWORD")
                keyAlias = config("NOVA_KEY_ALIAS")
                keyPassword = config("NOVA_KEY_PASSWORD").ifEmpty { config("NOVA_KEYSTORE_PASSWORD") }
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            signingConfig = when {
                hasReleaseSigning -> signingConfigs.getByName("release")
                requireReleaseSigning -> throw GradleException(
                    "Нет ключа подписи: NOVA_KEYSTORE_FILE пуст или файл не найден. " +
                        "Релиз часов нельзя подписывать debug-ключом — см. docs/SIGNING.md.",
                )
                else -> signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }

    // Общая сфера Нова с телефоном и компьютером.
    sourceSets.getByName("main").java.srcDir("../shared-ui/src/main/kotlin")

    lint {
        abortOnError = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.wear)
    implementation(libs.wear.compose.foundation)
    implementation(libs.play.services.wearable)
    // Health Connect на часах: оттуда берём посчитанный сон — его определяет система часов.
    implementation(libs.health.connect)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
